package com.pbtracker;

import com.pbtracker.SyncChecklist.Source;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class SyncChecklistTrackerTest
{
	private static final class Store implements PersistedFingerprintStore.ConfigStore
	{
		final Map<String, String> data = new HashMap<>();
		public String get(String key) { return data.get(key); }
		public void set(String key, String value) { data.put(key, value); }
		public void unset(String key) { data.remove(key); }
	}
	private final Store store = new Store();
	private final SyncChecklistTracker tracker = new SyncChecklistTracker(store);
	private SyncChecklistTracker.Ticket capture(double time)
	{
		return tracker.capture("backend/account/session", Map.of(Source.DUKE, Map.of("Duke Sucellus", time)));
	}
	private static SyncClient.PbEntryDto pb(String key, double time)
	{
		SyncClient.PbEntryDto pb = new SyncClient.PbEntryDto();
		pb.boss = key;
		pb.timeSeconds = time;
		return pb;
	}
	private static SyncChecklist.Entry entry(SyncChecklistTracker tracker, String scope, Source source)
	{
		return tracker.entries(scope).stream().filter(e -> e.source == source).findFirst().get();
	}
	private SyncChecklist.Entry duke() { return entry(tracker, "backend/account/session", Source.DUKE); }

	@Test public void equalBetterAndToleranceConfirm()
	{
		for (double time : new double[]{10, 9, 10.0000005})
		{
			tracker.confirm(capture(10), List.of(pb("duke sucellus", time)), 123);
			assertEquals(123, duke().lastSyncedAt);
			assertNull(duke().message);
		}
	}

	@Test public void missingSlowerGlobalAndInvalidDoNotConfirm()
	{
		for (List<SyncClient.PbEntryDto> rows : Arrays.asList(
			Collections.<SyncClient.PbEntryDto>emptyList(), List.of(pb("duke sucellus", 11)),
			List.of(pb("Vorkath", 1)), List.of(pb("duke sucellus", Double.NaN)),
			List.of(pb("duke sucellus", 0)), List.of(pb("duke sucellus", Double.POSITIVE_INFINITY))))
		{
			tracker.confirm(capture(10), rows, 123);
			assertEquals(0, duke().lastSyncedAt);
			assertNotNull(duke().message);
		}
	}

	@Test public void persistenceAndScopeIsolationOnlyStoreOpaqueTimestamps()
	{
		tracker.confirm(capture(10), List.of(pb("duke sucellus", 10)), 123);
		SyncChecklistTracker restarted = new SyncChecklistTracker(store);
		assertEquals(123, entry(restarted, "backend/account/session", Source.DUKE).lastSyncedAt);
		for (String scope : List.of("other/account/session", "backend/other/session", "backend/account/other"))
			assertEquals(0, entry(restarted, scope, Source.DUKE).lastSyncedAt);
		assertEquals(1, store.data.size());
		assertEquals("123", store.data.values().iterator().next());
		assertTrue(store.data.keySet().iterator().next().matches("syncChecklist\\.v1\\.[a-f0-9]{64}\\.duke"));
	}

	@Test public void pendingFailureAndNoRecordsRetainTimestampWithoutGreen()
	{
		tracker.confirm(capture(10), List.of(pb("duke sucellus", 10)), 123);
		SyncChecklistTracker.Ticket ticket = capture(9);
		assertEquals("Syncing...", duke().message);
		assertEquals(123, duke().lastSyncedAt);
		tracker.fail(ticket, null);
		assertNotNull(duke().message);
		assertEquals(123, duke().lastSyncedAt);
		tracker.noRecords("backend/account/session", Source.DUKE);
		assertNotNull(duke().message);
		assertEquals(123, duke().lastSyncedAt);
	}

	@Test public void staleCompletionsCannotOverrideNewerGeneration()
	{
		SyncChecklistTracker.Ticket old = capture(10), newer = capture(9);
		tracker.confirm(old, List.of(pb("duke sucellus", 8)), 100);
		assertEquals("Syncing...", duke().message);
		tracker.confirm(newer, List.of(pb("duke sucellus", 9)), 200);
		tracker.fail(old, "late failure");
		tracker.confirm(old, List.of(pb("duke sucellus", 8)), 300);
		assertEquals(200, duke().lastSyncedAt);
		assertNull(duke().message);
		SyncChecklistTracker.Ticket pending = capture(8);
		tracker.noRecords("backend/account/session", Source.DUKE);
		tracker.confirm(pending, List.of(pb("duke sucellus", 8)), 400);
		assertEquals(200, duke().lastSyncedAt);
		assertNotNull(duke().message);
	}

	@Test public void repeatInflightSuppressedButRetryAfterFailureAllowed()
	{
		SyncChecklistTracker.Ticket ticket = capture(10);
		assertNull(capture(10));
		tracker.fail(ticket, "failed");
		assertNotNull(capture(10));
	}

	@Test public void feedbackOnlyReportsNewlyVerifiedSourcesOnce()
	{
		SyncChecklistTracker.Ticket ticket = capture(10);
		assertEquals(Map.of(Source.DUKE, 1), tracker.confirm(ticket, List.of(pb("duke sucellus", 10)), 123));
		assertTrue(tracker.confirm(ticket, List.of(pb("duke sucellus", 10)), 124).isEmpty());
		SyncChecklistTracker.Ticket failed = capture(9);
		assertTrue(tracker.confirm(failed, List.of(), 125).isEmpty());
		SyncChecklistTracker.Ticket stale = capture(8);
		tracker.unread(stale.scope, Source.DUKE, "Read again");
		assertTrue(tracker.confirm(stale, List.of(pb("duke sucellus", 8)), 126).isEmpty());
	}

	@Test public void verificationIsPerSourceAndRequiresEveryExactKey()
	{
		SyncChecklistTracker.Ticket ticket = tracker.capture("s", Map.of(
			Source.DUKE, Map.of("Duke Sucellus", 10d, "Duke Sucellus - Awakened", 20d),
			Source.VARDORVIS, Map.of("Vardorvis", 30d)));
		tracker.confirm(ticket, List.of(pb("duke sucellus", 9), pb("vardorvis", 29)), 123);
		assertEquals(0, entry(tracker, "s", Source.DUKE).lastSyncedAt);
		assertNotNull(entry(tracker, "s", Source.DUKE).message);
		assertEquals(123, entry(tracker, "s", Source.VARDORVIS).lastSyncedAt);
	}

	@Test public void sanitizeAndImmutableSnapshot()
	{
		Map<String, Double> input = new HashMap<>();
		input.put("Duke Sucellus", 10d);
		input.put("unknown", 1d);
		input.put("Vorkath", Double.NaN);
		input.put("Zulrah", -1d);
		SyncChecklistTracker.Ticket ticket = tracker.capture("s", Map.of(Source.DUKE, input));
		input.clear();
		assertEquals(Map.of("Duke Sucellus", 10d), ticket.records.get(Source.DUKE));
		try { ticket.records.get(Source.DUKE).clear(); fail(); } catch (UnsupportedOperationException expected) { }
		try { ticket.records.clear(); fail(); } catch (UnsupportedOperationException expected) { }
		assertNull(tracker.capture("s", Map.of(Source.DUKE, Map.of("unknown", 1d))));
		assertNotNull(entry(tracker, "s", Source.DUKE).message);
	}

	@Test public void onlyExplicitAdventureRaidKeysConferRaidRows()
	{
		Map<String, Double> pbs = Map.of("Chambers of Xeric", 1d,
			"Theatre of Blood - Fastest Overall (3 player)", 2d,
			"Tombs of Amascut - Fastest Overall (1 player)", 3d,
			"Fractured Archive - Fastest Overall (1 player)", 4d);
		Map<Source, Map<String, Double>> rows = SyncChecklistTracker.sourcesFor(Source.ADVENTURE_LOG, pbs);
		assertFalse(rows.containsKey(Source.COX));
		assertTrue(rows.containsKey(Source.TOB));
		assertTrue(rows.containsKey(Source.TOA));
		assertTrue(rows.containsKey(Source.TFA));
		assertEquals(1, SyncChecklistTracker.sourcesFor(Source.TFA, pbs).size());
	}

	@Test public void evictedScopeCannotBeResurrectedByOldTicket()
	{
		SyncChecklistTracker.Ticket old = capture(10);
		for (int i = 0; i < 40; i++) tracker.entries("scope" + i);
		tracker.confirm(old, List.of(pb("duke sucellus", 10)), 123);
		assertEquals(0, duke().lastSyncedAt);
	}

	@Test public void delayedReadBackAfterSameAccountReloginCannotConfirmOrChat()
	{
		SyncChecklistTracker.Ticket old = capture(10);
		long oldGeneration = tracker.generation();
		tracker.invalidatePending(old.scope);
		assertNotEquals(oldGeneration, tracker.generation());
		assertNull(duke().message);
		SyncChecklistTracker.Ticket fresh = capture(10);
		assertNotNull(fresh);
		Map<Source, Integer> stale = tracker.confirm(old, List.of(pb("duke sucellus", 10)), 123);
		assertTrue(stale.isEmpty());
		assertNull(SyncChecklistFeedback.success(stale, true));
		assertEquals(0, duke().lastSyncedAt);
		assertEquals("Syncing...", duke().message);
		assertEquals(Map.of(Source.DUKE, 1), tracker.confirm(fresh, List.of(pb("duke sucellus", 10)), 456));
		assertEquals(456, duke().lastSyncedAt);
	}

	@Test public void logoutPreservesCompletedTimestampAndInvalidatesQueuedChatGeneration()
	{
		SyncChecklistTracker.Ticket completed = capture(10);
		long queuedChatGeneration = tracker.generation();
		assertFalse(tracker.confirm(completed, List.of(pb("duke sucellus", 10)), 123).isEmpty());
		SyncChecklistTracker.Ticket pending = capture(9);
		tracker.invalidatePending(pending.scope);
		assertNotEquals(queuedChatGeneration, tracker.generation());
		assertTrue(tracker.confirm(pending, List.of(pb("duke sucellus", 9)), 999).isEmpty());
		tracker.fail(pending, "stale failure");
		assertEquals(123, duke().lastSyncedAt);
		assertNull(duke().message);
		assertEquals(123, entry(new SyncChecklistTracker(store), pending.scope, Source.DUKE).lastSyncedAt);
	}
}
