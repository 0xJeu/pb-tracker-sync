package com.pbtracker;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * PBs the plugin's guards refused to send, waiting to ride the next sync so the
 * backend can show new chat-parsing leaks before players report them. Each
 * boss/time/reason is queued once per client session, which bounds how many
 * diagnostic-only requests a leak can trigger.
 */
final class SkippedPbQueue
{
	private final Set<String> seenThisSession = new HashSet<>();
	private final List<SyncClient.SkippedPb> pending = new ArrayList<>();

	synchronized void add(String boss, double seconds, String reason)
	{
		if (seenThisSession.add(boss.trim().toLowerCase() + "|" + seconds + "|" + reason))
		{
			pending.add(new SyncClient.SkippedPb(boss, seconds, reason));
		}
	}

	synchronized boolean isEmpty()
	{
		return pending.isEmpty();
	}

	/** Hands every pending skip to the caller; best-effort, so a failed send just loses them. */
	synchronized List<SyncClient.SkippedPb> drain()
	{
		List<SyncClient.SkippedPb> drained = new ArrayList<>(pending);
		pending.clear();
		return drained;
	}
}
