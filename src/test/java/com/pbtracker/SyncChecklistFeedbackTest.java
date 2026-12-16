package com.pbtracker;

import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;
import static com.pbtracker.SyncChecklist.Source.*;

public class SyncChecklistFeedbackTest
{
	@Test public void savedTfaRecordsDoNotImplyAllSectionsChecked()
	{
		String message = SyncChecklistFeedback.success(Map.of(TFA, 6), true, new TfaSyncProgress().snapshot("s"));
		assertTrue(message.endsWith("TFA setup: 0 of 9 sections checked."));
		assertNull(SyncChecklistFeedback.success(Map.of(), true, new TfaSyncProgress().snapshot("s")));
	}
	@Test public void adventureLogSummaryDoesNotDuplicateDerivedRaidMessages()
	{
		assertEquals("[PB Tracker - Local test] Adventure Log synced successfully (57 records).",
			SyncChecklistFeedback.success(Map.of(ADVENTURE_LOG, 57, COX, 11, TOB, 18, TOA, 12), true));
	}

	@Test public void onlyVerifiedSourcesProduceChat()
	{
		assertNull(SyncChecklistFeedback.success(Map.of(), false));
		assertNull(SyncChecklistFeedback.success(Map.of(TFA, 0), false));
		assertEquals("[PB Tracker] Vardorvis synced successfully (1 record).",
			SyncChecklistFeedback.success(Map.of(VARDORVIS, 1), false));
	}

	@Test public void independentSourcesKeepTheirOwnNames()
	{
		assertEquals("[PB Tracker] Adventure Log, Doom of Mokhaiotl synced successfully.",
			SyncChecklistFeedback.success(Map.of(ADVENTURE_LOG, 57, DOOM, 2, TOB, 18), false));
	}
}
