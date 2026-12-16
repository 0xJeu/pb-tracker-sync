package com.pbtracker;

import com.pbtracker.SyncChecklist.Entry;
import com.pbtracker.SyncChecklist.Source;
import java.util.*;

/** Pure, bounded bookkeeping; the caller owns network acknowledgement and identity checks. */
final class SyncChecklistTracker
{
	private static final int MAX_SCOPES = 32;
	private final PersistedFingerprintStore.ConfigStore store;
	private final Map<String, EnumMap<Source, State>> scopes = new LinkedHashMap<String, EnumMap<Source, State>>(16, .75f, true)
	{
		@Override protected boolean removeEldestEntry(Map.Entry<String, EnumMap<Source, State>> eldest)
		{
			return size() > MAX_SCOPES;
		}
	};
	private long sequence;
	private long loginGeneration;

	synchronized long generation() { return loginGeneration; }

	/** Called before leaving a login; persisted successful timestamps are untouched. */
	synchronized void invalidatePending(String scope)
	{
		loginGeneration++;
		EnumMap<Source, State> states = scopes.get(scope);
		if (states == null) return;
		for (State state : states.values())
		{
			state.token = ++sequence;
			if (state.pending != null) state.message = null;
			state.pending = null;
		}
	}

	private static final class State
	{
		long token;
		String message;
		Map<String, Double> pending;
	}

	static final class Ticket
	{
		final String scope;
		final Map<Source, Map<String, Double>> records;
		private final Map<Source, Long> tokens;
		private final SyncChecklistTracker owner;

		private Ticket(SyncChecklistTracker owner, String scope, Map<Source, Map<String, Double>> records, Map<Source, Long> tokens)
		{
			this.owner = owner;
			this.scope = scope;
			this.records = Collections.unmodifiableMap(records);
			this.tokens = Collections.unmodifiableMap(tokens);
		}
	}

	SyncChecklistTracker(PersistedFingerprintStore.ConfigStore store)
	{
		this.store = Objects.requireNonNull(store);
	}

	private EnumMap<Source, State> states(String scope)
	{
		return scopes.computeIfAbsent(Objects.requireNonNull(scope), ignored -> new EnumMap<>(Source.class));
	}

	synchronized Ticket capture(String scope, Map<Source, Map<String, Double>> records)
	{
		EnumMap<Source, State> states = states(scope);
		Map<Source, Map<String, Double>> captured = new EnumMap<>(Source.class);
		Map<Source, Long> tokens = new EnumMap<>(Source.class);
		if (records != null) for (Map.Entry<Source, Map<String, Double>> row : records.entrySet())
		{
			if (row.getKey() == null) continue;
			Map<String, Double> clean = sanitize(row.getValue());
			if (clean.isEmpty()) { noRecords(scope, row.getKey()); continue; }
			State state = states.computeIfAbsent(row.getKey(), ignored -> new State());
			if (clean.equals(state.pending)) continue;
			state.token = ++sequence;
			state.pending = clean;
			state.message = "Syncing...";
			captured.put(row.getKey(), clean);
			tokens.put(row.getKey(), state.token);
		}
		return captured.isEmpty() ? null : new Ticket(this, scope, captured, tokens);
	}

	synchronized List<Entry> entries(String scope)
	{
		EnumMap<Source, State> states = states(scope);
		List<Entry> result = new ArrayList<>();
		for (Source source : Source.values())
		{
			long timestamp = 0;
			try { timestamp = Math.max(0, Long.parseLong(store.get(key(scope, source)))); }
			catch (NumberFormatException ignored) { }
			State state = states.get(source);
			result.add(new Entry(source, timestamp, state == null ? null : state.message));
		}
		return Collections.unmodifiableList(result);
	}

	synchronized Map<Source, Integer> confirm(Ticket ticket, List<SyncClient.PbEntryDto> stored, long now)
	{
		Map<Source, Integer> confirmed = new EnumMap<>(Source.class);
		Map<String, Double> actual = new HashMap<>();
		if (stored != null) for (SyncClient.PbEntryDto pb : stored)
		{
			if (pb != null && pb.boss != null && valid(pb.timeSeconds))
				actual.merge(pb.boss.toLowerCase(Locale.ROOT), pb.timeSeconds, Math::min);
		}
		if (ticket == null || ticket.owner != this) return Collections.emptyMap();
		for (Map.Entry<Source, Map<String, Double>> row : ticket.records.entrySet())
		{
			State state = current(ticket, row.getKey());
			if (state == null) continue;
			boolean verified = row.getValue().entrySet().stream().allMatch(pb ->
				actual.containsKey(pb.getKey().toLowerCase(Locale.ROOT))
				&& actual.get(pb.getKey().toLowerCase(Locale.ROOT)) <= pb.getValue() + 1e-6);
			state.pending = null;
			state.message = verified && now > 0 ? null : "Sync failed";
			if (verified && now > 0)
			{
				store.set(key(ticket.scope, row.getKey()), Long.toString(now));
				confirmed.put(row.getKey(), row.getValue().size());
			}
		}
		return Collections.unmodifiableMap(confirmed);
	}

	synchronized void fail(Ticket ticket, String message)
	{
		if (ticket == null || ticket.owner != this) return;
		for (Source source : ticket.records.keySet())
		{
			State state = current(ticket, source);
			if (state == null) continue;
			state.pending = null;
			state.message = message == null || message.trim().isEmpty() ? "Sync failed" : message;
		}
	}

	synchronized void noRecords(String scope, Source source)
	{
		unread(scope, source, "No records");
	}

	synchronized void unread(String scope, Source source, String message)
	{
		State state = states(scope).computeIfAbsent(Objects.requireNonNull(source), ignored -> new State());
		state.token = ++sequence;
		state.pending = null;
		state.message = message;
	}

	private State current(Ticket ticket, Source source)
	{
		EnumMap<Source, State> states = scopes.get(ticket.scope);
		State state = states == null ? null : states.get(source);
		return state != null && state.pending != null && ticket.tokens.get(source) == state.token ? state : null;
	}

	private static String key(String scope, Source source)
	{
		return "syncChecklist.v1." + SyncFingerprint.compute(scope, "", Map.of()) + "." + source.key;
	}

	private static boolean valid(Double value)
	{
		return value != null && Double.isFinite(value) && value > 0;
	}

	private static Map<String, Double> sanitize(Map<String, Double> pbs)
	{
		Map<String, Double> clean = new TreeMap<>();
		if (pbs != null) pbs.forEach((key, value) ->
		{
			if (key != null && TrackedBosses.isTracked(key) && valid(value)) clean.put(key, value);
		});
		return Collections.unmodifiableMap(clean);
	}

	static Map<Source, Map<String, Double>> sourcesFor(Source primary, Map<String, Double> pbs)
	{
		Map<Source, Map<String, Double>> result = new EnumMap<>(Source.class);
		Map<String, Double> clean = sanitize(pbs);
		result.put(Objects.requireNonNull(primary), clean);
		if (primary == Source.ADVENTURE_LOG)
		{
			String[] prefixes = {"chambers of xeric - ", "theatre of blood - ", "tombs of amascut - ", "fractured archive - "};
			Source[] sources = {Source.COX, Source.TOB, Source.TOA, Source.TFA};
			for (int i = 0; i < prefixes.length; i++)
			{
				Map<String, Double> raid = new TreeMap<>();
				for (Map.Entry<String, Double> pb : clean.entrySet())
					if (pb.getKey().toLowerCase(Locale.ROOT).startsWith(prefixes[i])) raid.put(pb.getKey(), pb.getValue());
				if (!raid.isEmpty()) result.put(sources[i], Collections.unmodifiableMap(raid));
			}
		}
		return Collections.unmodifiableMap(result);
	}
}
