package com.pbtracker;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Build feedback only from newly verified source results, never an HTTP status alone. */
final class SyncChecklistFeedback
{
	private SyncChecklistFeedback() {}

	static String success(Map<SyncChecklist.Source, Integer> confirmed, boolean local, TfaSyncProgress.Snapshot progress)
	{
		String message = success(confirmed, local);
		if (message != null && progress != null && confirmed.containsKey(SyncChecklist.Source.TFA))
			message += " TFA setup: " + progress.checkedCount + " of 9 sections checked.";
		return message;
	}

	static String success(Map<SyncChecklist.Source, Integer> confirmed, boolean local)
	{
		if (confirmed == null || confirmed.isEmpty()) return null;
		List<SyncChecklist.Source> sources = new ArrayList<>();
		for (SyncChecklist.Source source : SyncChecklist.Source.values())
		{
			Integer count = confirmed.get(source);
			if (count == null || count <= 0) continue;
			// Raid credit derived from one Adventure Log read is not another upload.
			if (confirmed.containsKey(SyncChecklist.Source.ADVENTURE_LOG)
				&& (source == SyncChecklist.Source.COX || source == SyncChecklist.Source.TOB
					|| source == SyncChecklist.Source.TOA || source == SyncChecklist.Source.TFA)) continue;
			sources.add(source);
		}
		if (sources.isEmpty()) return null;
		String prefix = local ? "[PB Tracker - Local test] " : "[PB Tracker] ";
		if (sources.size() == 1)
		{
			SyncChecklist.Source source = sources.get(0);
			int count = confirmed.get(source);
			return prefix + source.label + " synced successfully (" + count + (count == 1 ? " record)." : " records).");
		}
		List<String> labels = new ArrayList<>();
		for (SyncChecklist.Source source : sources) labels.add(source.label);
		return prefix + String.join(", ", labels) + " synced successfully.";
	}
}
