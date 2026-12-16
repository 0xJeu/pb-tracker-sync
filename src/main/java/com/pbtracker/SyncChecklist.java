package com.pbtracker;

import java.util.List;

/** Presentation contract for account-scoped, server-acknowledged source syncs. */
final class SyncChecklist
{
	private SyncChecklist() {}

	enum Source
	{
		ADVENTURE_LOG("adventureLog", "Adventure Log", "Open your own Adventure Log and read the Counters page."),
		COX("cox", "Chambers of Xeric", "Personal PBs use your own Adventure Log. The outdoor Challenge Mode board is global."),
		TOB("tob", "Theatre of Blood", "Read the Theatre entrance scoreboard's Personal times, across the difficulty tabs."),
		TOA("toa", "Tombs of Amascut", "Read the Tombs lobby scoreboard's Personal times, across the difficulty tabs."),
		TFA("tfa", "The Fractured Archive", "Open Alliance records and read the Personal column for each section and team size with your records."),
		DOOM("doom", "Doom of Mokhaiotl", "Open the Doom scoreboard to read your personal delve times."),
		DUKE("duke", "Duke Sucellus", "Open Duke's scoreboard. Normal and awakened records are read separately."),
		LEVIATHAN("leviathan", "The Leviathan", "Open the Leviathan scoreboard. Normal and awakened records are read separately."),
		VARDORVIS("vardorvis", "Vardorvis", "Open the Vardorvis scoreboard. Normal and awakened records are read separately."),
		WHISPERER("whisperer", "The Whisperer", "Open the Whisperer scoreboard. Normal and awakened records are read separately.");

		final String key;
		final String label;
		final String instruction;

		Source(String key, String label, String instruction)
		{
			this.key = key;
			this.label = label;
			this.instruction = instruction;
		}
	}

	static final class Entry
	{
		final Source source;
		final long lastSyncedAt;
		final String message;

		Entry(Source source, long lastSyncedAt, String message)
		{
			this.source = source;
			this.lastSyncedAt = lastSyncedAt;
			this.message = message;
		}
	}

	static List<Entry> empty()
	{
		return java.util.Arrays.stream(Source.values()).map(source -> new Entry(source, 0, null))
			.collect(java.util.stream.Collectors.toList());
	}
}
