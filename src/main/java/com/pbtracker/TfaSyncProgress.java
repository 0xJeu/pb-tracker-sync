package com.pbtracker;

import java.util.*;

/** Manual observations plus optional compact historical evidence; never persists PB times. */
final class TfaSyncProgress
{
	static final List<String> NAMES = List.of("Overall", "Archive Guardian", "Ezekiel",
		"Bork and the Smorks", "Moia", "Dreadnoth the Jellied", "The Dagon'hai", "Xarth", "Ocellus");
	private static final class State
	{
		final Map<String, Double> observed = new HashMap<>();
		final Set<String> verified = new HashSet<>();
		final int[] read = new int[9], empty = new int[9], confirmed = new int[9];
	}
	private final Map<String, State> scopes = new LinkedHashMap<>(32, .75f, true);
	private final PersistedFingerprintStore.ConfigStore store;
	private String lastPersisted;
	private static final String STORE_KEY = "tfaProgress.v1";

	TfaSyncProgress() { this(null); }

	TfaSyncProgress(PersistedFingerprintStore.ConfigStore store)
	{
		this.store = store;
		if (store == null) return;
		try
		{
			String data = store.get(STORE_KEY);
			if (data == null || data.isEmpty()) return;
			Map<String, State> restored = new LinkedHashMap<>();
			for (String line : data.split(";", -1))
			{
				String[] fields = line.split(":", -1);
				if (fields.length != 28 || !fields[0].matches("[0-9a-f]{64}") || restored.containsKey(fields[0]))
					throw new IllegalArgumentException();
				State state = new State();
				for (int i = 0; i < 9; i++)
				{
					state.read[i] = mask(fields[1 + i * 3]);
					state.empty[i] = mask(fields[2 + i * 3]);
					state.confirmed[i] = mask(fields[3 + i * 3]);
					if ((state.empty[i] & ~state.read[i]) != 0 || (state.confirmed[i] & ~state.read[i]) != 0)
						throw new IllegalArgumentException();
				}
				restored.put(fields[0], state);
				if (restored.size() > 32) throw new IllegalArgumentException();
			}
			scopes.putAll(restored);
			lastPersisted = data;
		}
		catch (RuntimeException ignored) { scopes.clear(); }
	}

	private static int mask(String value)
	{
		if (!value.matches("[0-9a-f]{1,2}")) throw new IllegalArgumentException();
		return Integer.parseInt(value, 16);
	}

	private static String scopeKey(String scope)
	{
		return SyncFingerprint.compute(scope, "tfa-progress-v1", Collections.emptyMap());
	}

	private void persist()
	{
		if (store == null) return;
		StringJoiner lines = new StringJoiner(";");
		scopes.forEach((key, state) -> {
			StringBuilder line = new StringBuilder(key);
			for (int i = 0; i < 9; i++)
				line.append(':').append(Integer.toHexString(state.read[i]))
					.append(':').append(Integer.toHexString(state.empty[i]))
					.append(':').append(Integer.toHexString(state.confirmed[i]));
			lines.add(line.toString());
		});
		String value = lines.toString();
		if (value.equals(lastPersisted)) return;
		try { store.set(STORE_KEY, value); lastPersisted = value; }
		catch (RuntimeException ignored) { /* Session evidence remains available if config fails. */ }
	}

	synchronized void observe(String scope, Map<String, Map<Integer, Double>> rows)
	{
		if (scope == null || rows == null) return;
		State state = scopes.computeIfAbsent(scopeKey(scope), ignored -> new State());
		while (scopes.size() > 32) scopes.remove(scopes.keySet().iterator().next());
		for (String name : NAMES)
		{
			Map<Integer, Double> sizes = rows.get(name);
			if (sizes == null) continue;
			sizes.forEach((size, value) -> {
				if (size == null || size < 1 || size > 8 || value == null || !Double.isFinite(value) || value < 0) return;
				String key = TfaScoreboard.key(name, size);
				Double old = state.observed.put(key, value);
				if (!value.equals(old)) state.verified.remove(key);
				int index = NAMES.indexOf(name), bit = 1 << (size - 1);
				state.read[index] |= bit;
				if (value == 0) state.empty[index] |= bit;
				else state.empty[index] &= ~bit;
				if (!value.equals(old)) state.confirmed[index] &= ~bit;
			});
		}
		persist();
	}

	synchronized void confirm(String scope, List<SyncClient.PbEntryDto> saved)
	{
		State state = scope == null ? null : scopes.get(scopeKey(scope));
		if (state == null || saved == null) return;
		for (SyncClient.PbEntryDto entry : saved)
		{
			if (entry == null || entry.boss == null || !Double.isFinite(entry.timeSeconds) || entry.timeSeconds <= 0) continue;
			state.observed.forEach((key, value) -> {
				if (value > 0 && key.equalsIgnoreCase(entry.boss) && entry.timeSeconds <= value) state.verified.add(key);
			});
		}
		for (int i = 0; i < 9; i++)
			for (int size = 1; size <= 8; size++)
				if (state.verified.contains(TfaScoreboard.key(NAMES.get(i), size)))
					state.confirmed[i] |= 1 << (size - 1);
		persist();
	}

	synchronized void discardScope(String scope)
	{
		if (scope != null) scopes.remove(scopeKey(scope));
		persist();
	}

	synchronized Snapshot snapshot(String scope)
	{
		State state = scope == null ? null : scopes.get(scopeKey(scope));
		List<Section> sections = new ArrayList<>();
		for (String name : NAMES)
		{
			int read = 0, verified = 0, positives = 0;
			for (int size = 1; size <= 8; size++)
			{
				int index = NAMES.indexOf(name), bit = 1 << (size - 1);
				if (state == null || (state.read[index] & bit) == 0) continue;
				read++;
				if ((state.empty[index] & bit) == 0) positives++;
				if (((state.empty[index] | state.confirmed[index]) & bit) != 0) verified++;
			}
			sections.add(new Section(name, read, verified, positives == 0));
		}
		return new Snapshot(sections);
	}

	static final class Section
	{
		final String name;
		final int readSizes, verifiedSizes;
		private final boolean empty;
		Section(String name, int read, int verified, boolean empty)
		{ this.name = name; readSizes = read; verifiedSizes = verified; this.empty = empty; }
		boolean checked() { return readSizes == 8 && verifiedSizes == 8; }
		boolean noRecords() { return checked() && empty; }
	}

	static final class Snapshot
	{
		final List<Section> sections;
		final int checkedCount;
		Snapshot(List<Section> sections)
		{
			this.sections = Collections.unmodifiableList(new ArrayList<>(sections));
			checkedCount = (int) sections.stream().filter(Section::checked).count();
		}
		boolean complete() { return checkedCount == 9; }
		boolean noRecords() { return complete() && sections.stream().allMatch(Section::noRecords); }
	}
}
