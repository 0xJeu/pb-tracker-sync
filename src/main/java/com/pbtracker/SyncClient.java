package com.pbtracker;

import com.google.gson.Gson;
import lombok.extern.slf4j.Slf4j;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

import javax.inject.Inject;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Thin wrapper around RuneLite's shared OkHttpClient that talks to the PB
 * tracker backend: POSTs a player's personal bests, and (for the !pbr chat
 * command) does a blocking GET lookup of a player's synced PBs.
 */
@Slf4j
class SyncClient
{
	static final String DEFAULT_API_BASE_URL = "https://osrs-pb-tracker-backend.vercel.app";
	private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");

	private final OkHttpClient httpClient;
	private final Gson gson;
	private final PbTrackerConfig config;

	String apiBaseUrl()
	{
		String override = System.getProperty("pbtracker.apiBaseUrl");
		return override == null || override.isBlank() ? DEFAULT_API_BASE_URL : override.trim().replaceAll("/+$", "");
	}

	static String normalizeClanServerUrl(String raw)
	{
		if (raw == null || raw.isBlank()) return null;
		String value = raw.trim().replaceAll("/+$", "");
		HttpUrl url = HttpUrl.parse(value);
		if (url == null || !url.username().isEmpty() || !url.password().isEmpty()
			|| url.query() != null || url.fragment() != null) return null;

		String host = url.host();
		if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
		if (host.equalsIgnoreCase(HttpUrl.parse(DEFAULT_API_BASE_URL).host())) return null;
		return url.isHttps() || url.host().equals("localhost") || url.host().equals("127.0.0.1") ? value : null;
	}

	static final class ClanChoice
	{
		final String serverUrl;
		final String clanCode;
		final String legacyClanUrl;

		private ClanChoice(String serverUrl, String clanCode, String legacyClanUrl)
		{
			this.serverUrl = serverUrl;
			this.clanCode = clanCode;
			this.legacyClanUrl = legacyClanUrl;
		}

		String destination(String backend)
		{
			return part(backend) + part(serverUrl) + part(clanCode) + part(legacyClanUrl);
		}

		private static String part(String value)
		{
			return value == null ? "-1:" : value.length() + ":" + value;
		}
	}

	static ClanChoice clanChoice(String code, String server)
	{
		String url = normalizeClanServerUrl(server);
		if (code != null && !code.isBlank()) return new ClanChoice(url, code.trim(), null);
		return url == null ? new ClanChoice(null, "", null) : new ClanChoice(url, null, url);
	}

	ClanChoice clanChoice()
	{
		return clanChoice(config.clanCode(), config.clanServerUrl());
	}

	@Inject
	SyncClient(OkHttpClient httpClient, Gson gson, PbTrackerConfig config)
	{
		this.httpClient = httpClient;
		this.gson = gson;
		this.config = config;
	}

	void sync(String accountHash, String displayName, Map<String, Double> pbs, String installSecret, Callback callback)
	{
		sync(accountHash, displayName, pbs, List.of(), installSecret, callback);
	}

	/** Same as above, plus PBs the plugin's guards refused to send (diagnostics only). */
	void sync(String accountHash, String displayName, Map<String, Double> pbs, List<SkippedPb> skipped,
		String installSecret, Callback callback)
	{
		syncAt(apiBaseUrl(), accountHash, displayName, pbs, skipped, installSecret, callback);
	}

	void syncAt(String capturedApiBase, String accountHash, String displayName, Map<String, Double> pbs, String installSecret, Callback callback)
	{
		syncAt(capturedApiBase, accountHash, displayName, pbs, List.of(), installSecret, callback);
	}

	void syncAt(String capturedApiBase, String accountHash, String displayName, Map<String, Double> pbs,
		List<SkippedPb> skipped, String installSecret, Callback callback)
	{
		syncAt(capturedApiBase, accountHash, displayName, pbs, skipped, installSecret, clanChoice(), null, null, callback);
	}

	void syncAt(String base, String accountHash, String displayName, Map<String, Double> pbs,
		List<SkippedPb> skipped, String installSecret, ClanChoice choice, Map<String, Double> rawPbs,
		Boolean preciseTiming, Callback callback)
	{
		if (pbs.isEmpty() && skipped.isEmpty()) return;

		SyncPayload payload = new SyncPayload(accountHash, displayName, pbs, installSecret,
			skipped.isEmpty() ? null : skipped);
		payload.rawPbs = rawPbs;
		payload.preciseTiming = preciseTiming;
		payload.clanCode = choice.clanCode;
		payload.legacyClanUrl = choice.legacyClanUrl;
		post(base, payload, callback);
		sendClan(choice, accountHash, displayName, pbs, skipped, installSecret);
	}

	private void post(String base, SyncPayload payload, Callback callback)
	{
		Request request = new Request.Builder()
			.url(base + "/api/sync")
			.post(RequestBody.create(JSON, gson.toJson(payload)))
			.build();
		httpClient.newCall(request).enqueue(callback);
	}

	void sendClan(ClanChoice choice, String hash, String name, Map<String, Double> pbs,
		List<SkippedPb> skipped, String secret)
	{
		if (choice.serverUrl == null) return;
		try
		{
			SyncPayload payload = new SyncPayload(hash, name, pbs, secret, skipped.isEmpty() ? null : skipped);
			post(choice.serverUrl, payload, new Callback()
			{
				@Override
				public void onFailure(Call call, IOException error)
				{
					log.debug("Clan sync failed");
				}

				@Override
				public void onResponse(Call call, Response response)
				{
					response.close();
					if (!response.isSuccessful()) log.debug("Clan sync returned {}", response.code());
				}
			});
		}
		catch (RuntimeException error)
		{
			log.debug("Could not enqueue clan sync");
		}
	}

	SyncErrorResponse parseSyncErrorResponse(Response response)
	{
		ResponseBody responseBody = response.body();
		if (responseBody == null)
		{
			return SyncErrorResponse.unknown();
		}

		try
		{
			return parseSyncErrorBody(gson, responseBody.string());
		}
		catch (IOException | RuntimeException ignored)
		{
			// Do not log the response body: a self-hosted endpoint could put
			// request credentials or other sensitive data into an error body.
			return SyncErrorResponse.unknown();
		}
	}

	static SyncErrorResponse parseSyncErrorBody(Gson gson, String body)
	{
		if (body == null || body.trim().isEmpty())
		{
			return SyncErrorResponse.unknown();
		}

		try
		{
			SyncErrorResponse parsed = gson.fromJson(body, SyncErrorResponse.class);
			if (parsed == null)
			{
				return SyncErrorResponse.unknown();
			}

			String code = parsed.code == null || parsed.code.trim().isEmpty()
				? "UNKNOWN"
				: parsed.code.trim().toUpperCase(Locale.ROOT);
			Integer recoveryId = parsed.recoveryId != null && parsed.recoveryId > 0 ? parsed.recoveryId : null;
			Long retryAfterSeconds = parsed.retryAfterSeconds != null && parsed.retryAfterSeconds > 0
				? parsed.retryAfterSeconds
				: null;
			return new SyncErrorResponse(code, recoveryId, retryAfterSeconds);
		}
		catch (RuntimeException ignored)
		{
			return SyncErrorResponse.unknown();
		}
	}

	/**
	 * Blocking GET of a player's synced PBs, for the !pbr chat command.
	 * Safe to call directly from a registerCommandAsync handler - those
	 * already run off the client thread, the same way RuneLite's own
	 * built-in hiscore-lookup commands (e.g. !lvl) make a blocking network
	 * call directly rather than needing their own executor/callback.
	 */
	PlayerLookupResult lookupPlayer(String displayName)
	{
		String base = apiBaseUrl();
		String encodedName = URLEncoder.encode(displayName, StandardCharsets.UTF_8).replace("+", "%20");
		String url = base + "/api/players/" + encodedName;
		return lookupPlayerUrl(url);
	}

	PlayerLookupResult lookupPlayerById(int id)
	{
		return lookupPlayerById(id, apiBaseUrl());
	}

	PlayerLookupResult lookupPlayerById(int id, String capturedApiBase)
	{
		if (id <= 0) return PlayerLookupResult.error();
		return lookupPlayerUrl(capturedApiBase + "/api/players/by-id/" + id);
	}

	private PlayerLookupResult lookupPlayerUrl(String url)
	{
		Request request = new Request.Builder().url(url).get().build();

		try (Response response = httpClient.newCall(request).execute())
		{
			if (response.code() == 404)
			{
				return PlayerLookupResult.notFound();
			}
			if (!response.isSuccessful())
			{
				return PlayerLookupResult.error();
			}

			ResponseBody responseBody = response.body();
			String body = responseBody == null ? null : responseBody.string();
			if (body == null)
			{
				return PlayerLookupResult.error();
			}

			PlayerLookupResponse parsed = gson.fromJson(body, PlayerLookupResponse.class);
			if (parsed == null)
			{
				return PlayerLookupResult.error();
			}
			if (Boolean.TRUE.equals(parsed.ambiguous))
			{
				return PlayerLookupResult.ambiguous();
			}
			if (parsed.pbs != null)
			{
				parsed.pbs = parsed.pbs.stream()
					.filter(pb -> TrackedBosses.isTracked(pb.boss))
					.collect(Collectors.toList());
			}

			return PlayerLookupResult.found(parsed);
		}
		catch (IOException | RuntimeException e)
		{
			return PlayerLookupResult.error();
		}
	}

	/** Blocking GET of every tracked boss key - for the side panel's boss picker. Returns an empty list on any failure. */
	List<String> getBosses()
	{
		String base = apiBaseUrl();
		Request request = new Request.Builder().url(base + "/api/bosses").get().build();

		try (Response response = httpClient.newCall(request).execute())
		{
			if (!response.isSuccessful())
			{
				return java.util.Collections.emptyList();
			}
			ResponseBody responseBody = response.body();
			String body = responseBody == null ? null : responseBody.string();
			if (body == null)
			{
				return java.util.Collections.emptyList();
			}
			String[] bosses = gson.fromJson(body, String[].class);
			if (bosses == null)
			{
				return java.util.Collections.emptyList();
			}
			return java.util.Arrays.stream(bosses)
				.filter(TrackedBosses::isTracked)
				.collect(Collectors.toList());
		}
		catch (IOException | RuntimeException e)
		{
			return java.util.Collections.emptyList();
		}
	}

	/** Blocking GET of a boss's leaderboard - for the side panel's Bosses tab. Returns null on failure. */
	List<LeaderboardRow> getLeaderboard(String boss, int limit, String highlight)
	{
		String base = apiBaseUrl();
		Request request = new Request.Builder().url(buildLeaderboardUrl(base, boss, limit, highlight)).get().build();

		try (Response response = httpClient.newCall(request).execute())
		{
			if (!response.isSuccessful())
			{
				return null;
			}
			ResponseBody responseBody = response.body();
			String body = responseBody == null ? null : responseBody.string();
			if (body == null)
			{
				return null;
			}
			LeaderboardRow[] rows = gson.fromJson(body, LeaderboardRow[].class);
			return rows == null ? java.util.Collections.emptyList() : java.util.Arrays.asList(rows);
		}
		catch (IOException | RuntimeException e)
		{
			return null;
		}
	}

	static String buildLeaderboardUrl(String base, String boss, int limit, String highlight)
	{
		String normalizedBase = base == null ? "" : base.replaceAll("/+$", "");
		String encodedBoss = URLEncoder.encode(boss, StandardCharsets.UTF_8).replace("+", "%20");
		StringBuilder url = new StringBuilder(normalizedBase)
			.append("/api/leaderboard/")
			.append(encodedBoss)
			.append("?limit=")
			.append(limit);
		if (highlight != null && !highlight.trim().isEmpty())
		{
			url.append("&highlight=")
				.append(URLEncoder.encode(highlight, StandardCharsets.UTF_8).replace("+", "%20"));
		}
		return url.toString();
	}

	static class LeaderboardRow
	{
		String displayName;
		double timeSeconds;
		String updatedAt;
	}

	static class SyncResponseDto
	{
		Boolean ok;
		Integer playerId;
		Integer received;
		Integer updated;
		Boolean metadataChanged;
		Boolean deduplicated;
	}

	/** Best-effort parse of the sync response body; returns an all-null result on any parse failure so callers fail safe (no forced refresh, no crash). */
	SyncResponseDto parseSyncResponse(Response response)
	{
		try
		{
			ResponseBody body = response.body();
			String json = body == null ? null : body.string();
			if (json == null)
			{
				return new SyncResponseDto();
			}
			SyncResponseDto parsed = gson.fromJson(json, SyncResponseDto.class);
			return parsed == null ? new SyncResponseDto() : parsed;
		}
		catch (IOException | RuntimeException e)
		{
			return new SyncResponseDto();
		}
	}

	private static class SyncPayload
	{
		final String accountHash;
		final String displayName;
		final Map<String, Double> pbs;
		final String installSecret;
		// Gson omits null, so older payloads are unchanged when nothing was skipped.
		final List<SkippedPb> skipped;
		Map<String, Double> rawPbs;
		Boolean preciseTiming;
		String clanCode;
		String legacyClanUrl;

		SyncPayload(String accountHash, String displayName, Map<String, Double> pbs, String installSecret,
			List<SkippedPb> skipped)
		{
			this.accountHash = accountHash;
			this.displayName = displayName;
			this.pbs = pbs;
			this.installSecret = installSecret;
			this.skipped = skipped;
		}
	}

	/** A PB the plugin refused to send, and why: below_floor, phase_leak or delve_leak. */
	static final class SkippedPb
	{
		final String boss;
		final double seconds;
		final String reason;

		SkippedPb(String boss, double seconds, String reason)
		{
			this.boss = boss;
			this.seconds = seconds;
			this.reason = reason;
		}
	}

	static final class SyncErrorResponse
	{
		final String code;
		final Integer recoveryId;
		final Long retryAfterSeconds;

		private SyncErrorResponse(String code, Integer recoveryId, Long retryAfterSeconds)
		{
			this.code = code;
			this.recoveryId = recoveryId;
			this.retryAfterSeconds = retryAfterSeconds;
		}

		private static SyncErrorResponse unknown()
		{
			return new SyncErrorResponse("UNKNOWN", null, null);
		}
	}

	/**
	 * Mirrors the backend's GET /api/players/:name response shape. `pbs` is
	 * null/absent on an ambiguous match (the endpoint returns `matches`
	 * instead, which the !pbr command has no use for and doesn't parse).
	 */
	static class PlayerLookupResponse
	{
		Integer id;
		String displayName;
		String updatedAt;
		List<PbEntryDto> pbs;
		Boolean ambiguous;
	}

	static class PbEntryDto
	{
		String boss;
		double timeSeconds;
		String updatedAt;
		int rank;
	}

	enum LookupKind
	{
		FOUND,
		NOT_FOUND,
		AMBIGUOUS,
		ERROR
	}

	/**
	 * Small result type so callers (the !pbr command) can branch on exactly
	 * why a lookup didn't produce PB data, instead of collapsing 404/
	 * ambiguous/network-failure into a single null.
	 */
	static class PlayerLookupResult
	{
		final LookupKind kind;
		final PlayerLookupResponse player;

		private PlayerLookupResult(LookupKind kind, PlayerLookupResponse player)
		{
			this.kind = kind;
			this.player = player;
		}

		static PlayerLookupResult found(PlayerLookupResponse player)
		{
			return new PlayerLookupResult(LookupKind.FOUND, player);
		}

		static PlayerLookupResult notFound()
		{
			return new PlayerLookupResult(LookupKind.NOT_FOUND, null);
		}

		static PlayerLookupResult ambiguous()
		{
			return new PlayerLookupResult(LookupKind.AMBIGUOUS, null);
		}

		static PlayerLookupResult error()
		{
			return new PlayerLookupResult(LookupKind.ERROR, null);
		}
	}
}
