package com.pbtracker;

import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class TfaSyncProgressTest
{
	private static final class Store implements PersistedFingerprintStore.ConfigStore
	{
		final Map<String, String> values = new HashMap<>();
		public String get(String key) { return values.get(key); }
		public void set(String key, String value) { values.put(key, value); }
		public void unset(String key) { values.remove(key); }
	}

	@Test public void restartRestoresHistoryButNeverConfirmsUnknownTimes()
	{
		Store store = new Store();
		TfaSyncProgress first = new TfaSyncProgress(store);
		Map<Integer, Double> empty = new HashMap<>();
		for (int i = 1; i <= 8; i++) empty.put(i, 0.0);
		for (String section : TfaSyncProgress.NAMES) first.observe("private-account", Map.of(section, empty));
		first.observe("partial", Map.of("Overall", Map.of(1, 3.6, 2, 0.0)));
		first.observe("pending", Map.of("Overall", empty));
		first.observe("pending", Map.of("Overall", Map.of(1, 3.6)));
		assertFalse(store.values.toString().contains("private-account"));
		TfaSyncProgress restored = new TfaSyncProgress(store);
		assertTrue(restored.snapshot("private-account").noRecords());
		assertEquals(2, restored.snapshot("partial").sections.get(0).readSizes);
		assertEquals(8, restored.snapshot("pending").sections.get(0).readSizes);
		assertFalse(restored.snapshot("pending").sections.get(0).checked());
		assertEquals(0, restored.snapshot("new-walkthrough").checkedCount);
		SyncClient.PbEntryDto saved = new SyncClient.PbEntryDto();
		saved.boss = TfaScoreboard.key("Overall", 1);
		saved.timeSeconds = 3.0;
		restored.confirm("pending", List.of(saved));
		assertFalse(restored.snapshot("pending").sections.get(0).checked());
		restored.observe("pending", Map.of("Overall", Map.of(1, 3.6)));
		restored.confirm("pending", List.of(saved));
		assertTrue(restored.snapshot("pending").sections.get(0).checked());
		TfaSyncProgress again = new TfaSyncProgress(store);
		assertTrue(again.snapshot("pending").sections.get(0).checked());
		again.observe("pending", Map.of("Overall", Map.of(1, 3.6)));
		assertFalse(again.snapshot("pending").sections.get(0).checked());
		again.confirm("pending", List.of(saved));
		assertTrue(again.snapshot("pending").sections.get(0).checked());
		again.discardScope("pending");
		assertEquals(0, new TfaSyncProgress(store).snapshot("pending").checkedCount);
	}

	@Test public void corruptStoreFailsClosedAndPersistedScopesStayBounded()
	{
		Store store = new Store();
		store.set("tfaProgress.v1", "corrupt");
		TfaSyncProgress progress = new TfaSyncProgress(store);
		assertEquals(0, progress.snapshot("scope").checkedCount);
		for (int i = 0; i <= 32; i++)
			progress.observe("scope" + i, Map.of("Overall", Map.of(1, 0.0)));
		assertEquals(32, store.get("tfaProgress.v1").split(";").length);
		TfaSyncProgress restored = new TfaSyncProgress(store);
		assertEquals(0, restored.snapshot("scope0").sections.get(0).readSizes);
		assertEquals(1, restored.snapshot("scope32").sections.get(0).readSizes);
		store.set("tfaProgress.v1", store.get("tfaProgress.v1").replaceFirst(":1:1:0", ":0:1:0"));
		assertEquals(0, new TfaSyncProgress(store).snapshot("scope32").sections.get(0).readSizes);
	}

	@Test public void partialScrollsMergeButChangedPositiveNeedsNewReadback()
	{
		TfaSyncProgress progress = new TfaSyncProgress();
		Map<Integer, Double> rows = new HashMap<>();
		for (int i = 1; i <= 6; i++) rows.put(i, 0.0);
		progress.observe("scope", Map.of("Overall", rows));
		assertFalse(progress.snapshot("scope").sections.get(0).checked());
		progress.observe("scope", Map.of("Overall", Map.of(7, 0.0, 8, 12.6)));
		assertEquals(8, progress.snapshot("scope").sections.get(0).readSizes);
		assertFalse(progress.snapshot("scope").sections.get(0).checked());
		SyncClient.PbEntryDto saved = new SyncClient.PbEntryDto();
		saved.boss = TfaScoreboard.key("Overall", 8).toLowerCase(Locale.ROOT);
		saved.timeSeconds = 12.0;
		progress.confirm("scope", List.of(saved));
		assertTrue(progress.snapshot("scope").sections.get(0).checked());
		progress.observe("scope", Map.of("Overall", Map.of(8, 11.4)));
		assertFalse(progress.snapshot("scope").sections.get(0).checked());
		progress.confirm("scope", List.of(saved));
		assertFalse(progress.snapshot("scope").sections.get(0).checked());
		progress.discardScope("scope");
		assertEquals(0, progress.snapshot("scope").sections.get(0).readSizes);
	}

	@Test public void explicitEmptyAllSectionsAndBoundedScopes()
	{
		TfaSyncProgress progress = new TfaSyncProgress();
		Map<Integer, Double> empty = new HashMap<>();
		for (int i = 1; i <= 8; i++) empty.put(i, 0.0);
		for (String section : TfaSyncProgress.NAMES) progress.observe("first", Map.of(section, empty));
		assertTrue(progress.snapshot("first").complete());
		assertTrue(progress.snapshot("first").noRecords());
		for (int i = 0; i < 32; i++) progress.observe("other" + i, Map.of());
		assertEquals(0, progress.snapshot("first").checkedCount);
		assertEquals(9, progress.snapshot("unknown").sections.size());
	}
}
