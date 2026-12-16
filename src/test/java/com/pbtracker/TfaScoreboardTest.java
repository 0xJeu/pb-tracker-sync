package com.pbtracker;

import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public class TfaScoreboardTest
{
	@Test public void loadedRowsDoNotNeedCanvasVisibilityAndBorkKeepsCanonicalKey()
	{
		List<TfaScoreboard.Cell> cells = table("Bork");
		cells.removeIf(c -> c.bounds.y >= 100);
		for (int size = 1; size <= 8; size++)
		{
			int y = 100 + size * 40;
			cells.add(cell(size + " Player", 10, y));
			cells.add(cell(size == 8 ? "-" : "2:03.00", 150, y));
			cells.add(cell("1:00.00", 250, y));
		}
		TfaScoreboard.Scan scan = TfaScoreboard.scanTables(subtree(cells));
		assertEquals(8, scan.rows.get("Bork and the Smorks").size());
		assertEquals(0.0, scan.rows.get("Bork and the Smorks").get(8), 0.0);
		assertEquals(7, scan.pbs.size());
		TfaSyncProgress progress = new TfaSyncProgress();
		progress.observe("test", scan.rows);
		List<SyncClient.PbEntryDto> saved = new ArrayList<>();
		scan.pbs.forEach((key, seconds) -> {
			SyncClient.PbEntryDto entry = new SyncClient.PbEntryDto();
			entry.boss = key;
			entry.timeSeconds = seconds;
			saved.add(entry);
		});
		progress.confirm("test", saved);
		assertTrue(progress.snapshot("test").sections.stream()
			.filter(s -> s.name.equals("Bork and the Smorks")).findFirst().get().checked());
	}

	@Test public void observationDistinguishesDashFromRoundedAndUnknown()
	{
		List<TfaScoreboard.Cell> cells = table("Dreadnoth");
		cells.set(9, cell("-", 150, 100));
		cells.set(14, cell("18:20", 150, 130));
		TfaScoreboard.Scan scan = TfaScoreboard.scan(cells);
		assertEquals(Map.of(1, 0.0), scan.rows.get("Dreadnoth the Jellied"));
		assertTrue(scan.pbs.isEmpty());
		// Rounded times are never PBs, but are kept for the tfa_rounded diagnostic.
		assertEquals(Map.of("Fractured Archive - Dreadnoth the Jellied - Fastest Overall (8 players)", 1100.0), scan.rounded);
		assertEquals(scan.rounded, TfaScoreboard.scanTables(subtree(cells)).rounded);
		assertTrue(TfaScoreboard.parse(cells).isEmpty());
		assertEquals(scan.rows, TfaScoreboard.scanTables(subtree(cells)).rows);
		assertTrue(TfaScoreboard.scanTables(widget(null, new Rectangle(),
			subtree(cells), subtree(cells))).rows.isEmpty());
	}

	private net.runelite.api.widgets.Widget widget(String text, Rectangle bounds,
		net.runelite.api.widgets.Widget... children)
	{
		return (net.runelite.api.widgets.Widget) java.lang.reflect.Proxy.newProxyInstance(
			getClass().getClassLoader(), new Class<?>[]{net.runelite.api.widgets.Widget.class},
			(proxy, method, args) -> {
				switch (method.getName())
				{
					case "getText": return text;
					case "getBounds": throw new AssertionError("Do not use clipped canvas bounds for loaded rows");
					case "getRelativeX": return bounds.x;
					case "getRelativeY": return bounds.y;
					case "getWidth": return bounds.width;
					case "getHeight": return bounds.height;
					case "isHidden": return false;
					case "getChildren": case "getDynamicChildren": case "getStaticChildren": return children;
					case "equals": return proxy == args[0];
					case "hashCode": return System.identityHashCode(proxy);
					default: throw new UnsupportedOperationException(method.getName());
				}
			});
	}

	private net.runelite.api.widgets.Widget subtree(List<TfaScoreboard.Cell> cells)
	{
		return widget(null, new Rectangle(), cells.stream()
			.map(c -> widget(c.text, c.bounds)).toArray(net.runelite.api.widgets.Widget[]::new));
	}

	@Test public void isolatedTablesWithOverlappingCoordinatesAndRepeatedChildArrays()
	{
		List<TfaScoreboard.Cell> encounter = table("Dreadnoth");
		encounter.add(cell("Completions (Practice)", 10, 40));
		net.runelite.api.widgets.Widget overall = subtree(table("Overall"));
		net.runelite.api.widgets.Widget root = widget(null, new Rectangle(), overall, subtree(encounter));
		assertEquals(4, TfaScoreboard.parseTables(root).size());
		assertTrue(TfaScoreboard.parseTables(root).containsKey(
			"Fractured Archive - Dreadnoth the Jellied - Fastest Overall (solo)"));
		assertEquals(2, TfaScoreboard.parseTables(overall).size());
		assertTrue(TfaScoreboard.parseTables(widget(null, new Rectangle(), overall,
			subtree(table("Overall")))).isEmpty());
	}

	@Test public void loggedEncounterGeometryAllowsPracticeCountButNotRoundedTimes()
	{
		// client.log: header y=48, practice count y=109, completion y=149,
		// first team row y=169; offscreen cells retain positive dimensions.
		List<TfaScoreboard.Cell> cells = new ArrayList<>(List.of(
			new TfaScoreboard.Cell("Dreadnoth", new Rectangle(81, 48, 127, 19)),
			new TfaScoreboard.Cell("Personal", new Rectangle(213, 48, 84, 19)),
			new TfaScoreboard.Cell("Global", new Rectangle(302, 48, 84, 19)),
			new TfaScoreboard.Cell("Completions (Practice)", new Rectangle(83, 109, 123, 19)),
			new TfaScoreboard.Cell("Completion Time", new Rectangle(83, 149, 123, 19)),
			new TfaScoreboard.Cell("2 Player", new Rectangle(83, 189, 123, 19)),
			new TfaScoreboard.Cell("2:49", new Rectangle(213, 189, 84, 19)),
			new TfaScoreboard.Cell("Personal", new Rectangle(-1, -1, 84, 19))));
		assertTrue(TfaScoreboard.parse(cells).isEmpty());
		cells.set(6, new TfaScoreboard.Cell("2:49.20", new Rectangle(213, 189, 84, 19)));
		assertEquals(1, TfaScoreboard.parse(cells).size());
		assertEquals(7, TfaScoreboard.cells(subtree(cells)).size());
		cells.add(cell("Completion Time (Practice)", 10, 250));
		assertTrue(TfaScoreboard.parse(cells).isEmpty());
	}

	private TfaScoreboard.Cell cell(String text, int x, int y)
	{
		return new TfaScoreboard.Cell(text, new Rectangle(x, y, 90, 20));
	}

	private List<TfaScoreboard.Cell> table(String section)
	{
		return new ArrayList<>(List.of(cell(section, 10, 10), cell("Personal", 150, 10),
			cell("Global", 250, 10), cell("Global Today", 350, 10), cell("World Today", 450, 10),
			cell("Completions", 10, 40), cell("123", 150, 40), cell("Completion Time", 10, 70),
			cell("1 Player", 10, 100), cell("27:54.60", 150, 100), cell("19:00.00", 250, 100),
			cell("1:00.00", 350, 100), cell("2:00.00", 450, 100),
			cell("8 Players", 10, 130), cell("18:20.40", 150, 130), cell("12:00.00", 250, 130)));
	}

	@Test public void capturesPersonalOnlyAndPreservesPrecision()
	{
		Map<String, Double> result = TfaScoreboard.parse(table("Overall"));
		assertEquals(2, result.size());
		assertEquals(1674.6, result.get("Fractured Archive - Fastest Overall (solo)"), .0001);
		assertEquals(1100.4, result.get("Fractured Archive - Fastest Overall (8 players)"), .0001);
	}

	@Test public void encounterLabelsNeverBecomeStandaloneBosses()
	{
		Map<String, Double> result = TfaScoreboard.parse(table("Ocellus"));
		assertTrue(result.containsKey("Fractured Archive - Ocellus - Fastest Overall (solo)"));
		result.keySet().forEach(key -> assertTrue(TrackedBosses.isTracked(key)));
	}

	@Test public void everySectionAndTeamSizeUsesTheSameCanonicalContract()
	{
		List<String> keys = new ArrayList<>();
		for (String section : List.of("Overall", "Archive Guardian", "Ezekiel", "Bork and the Smorks",
			"Moia", "Dreadnoth the Jellied", "The Dagon'hai", "Xarth", "Ocellus"))
		{
			for (int size = 1; size <= 8; size++)
			{
				List<TfaScoreboard.Cell> cells = table(section);
				cells.removeIf(c -> c.bounds.y == 130);
				cells.set(8, cell(size + " Player", 10, 100));
				Map<String, Double> parsed = TfaScoreboard.parse(cells);
				assertEquals(1, parsed.size());
				String key = parsed.keySet().iterator().next();
				assertTrue(TrackedBosses.isTracked(key));
				keys.add(key);
			}
		}
		assertEquals(72, new java.util.HashSet<>(keys).size());
		assertEquals(1, BossGroups.getRaidBases(keys).size());
		assertEquals(9, BossGroups.getRaidModes(keys, "fractured archive").size());
	}

	@Test public void missingOrAmbiguousHeadersFailClosed()
	{
		List<TfaScoreboard.Cell> cells = table("Overall");
		cells.removeIf(c -> c.text.equals("Personal"));
		assertTrue(TfaScoreboard.parse(cells).isEmpty());
		cells = table("Overall");
		cells.add(cell("Personal", 160, 10));
		assertTrue(TfaScoreboard.parse(cells).isEmpty());
		assertTrue(TfaScoreboard.parse(table("Party")).isEmpty());
	}

	@Test public void noTimeRoundedTimeInvalidAndDuplicateRowsAreNotGuessed()
	{
		for (String raw : List.of("-", "27:54", "0:00.00", "1:99.00", "not a time"))
		{
			List<TfaScoreboard.Cell> cells = table("Overall");
			cells.set(9, cell(raw, 150, 100));
			assertEquals(1, TfaScoreboard.parse(cells).size());
		}
		List<TfaScoreboard.Cell> cells = table("Overall");
		cells.add(cell("1 Player", 10, 160));
		assertTrue(TfaScoreboard.parse(cells).isEmpty());
	}

	@Test public void practiceAndGlobalOnlyTablesAreNotPersonalPbs()
	{
		List<TfaScoreboard.Cell> cells = table("Overall");
		cells.add(cell("Practice Mode", 0, 0));
		assertTrue(TfaScoreboard.parse(cells).isEmpty());
		cells = table("Overall");
		cells.removeIf(c -> c.bounds.x == 150 && c.bounds.y > 10);
		assertTrue(TfaScoreboard.parse(cells).isEmpty());
	}

	@Test public void newKeysAreStrictAndOnlyTheBareChatPbSyncs()
	{
		assertTrue(TrackedBosses.isTracked("Fractured Archive"));
		assertTrue(TrackedBosses.isTracked("Fractured Archive - Fastest Overall (solo)"));
		assertFalse(TrackedBosses.isTracked("Fractured Archive - Fastest Overall (9 players)"));
		assertFalse(TrackedBosses.isTracked("Fractured Archive - Fastest Overall (1 player)"));
		assertFalse(TrackedBosses.isTracked("Fractured Archive - Fastest Overall (3 player)"));
		assertFalse(TrackedBosses.isTracked("Fractured Archive - Global - Fastest Overall (solo)"));
		assertFalse(TrackedBosses.isTracked("Fractured Archive - Practice - Fastest Overall (solo)"));
		// The bare chat PB is the existing full-raid record (PR #81); keep it syncing.
		assertTrue(PbTrackerPlugin.shouldSyncRawPersonalBest("fractured archive"));
		assertTrue(PbTrackerPlugin.shouldSyncRawPersonalBest("The Fractured Archive"));
		assertFalse(PbTrackerPlugin.shouldSyncRawPersonalBest("fractured archive ocellus"));
		assertFalse(PbTrackerPlugin.shouldSyncRawPersonalBest("fractured archive 3 players"));
		assertEquals("fractured archive", PbTrackerPlugin.resolveBossAlias("tfa"));
	}

	@Test public void chatLookupSoloAndNumericSizeNeverSubstituteAnEncounter()
	{
		SyncClient.PbEntryDto overall = new SyncClient.PbEntryDto();
		overall.boss = "fractured archive - fastest overall (solo)";
		overall.timeSeconds = 1674.6;
		SyncClient.PbEntryDto encounter = new SyncClient.PbEntryDto();
		encounter.boss = "fractured archive - ocellus - fastest overall (solo)";
		encounter.timeSeconds = 100.2;
		assertSame(overall, PbTrackerPlugin.findPbrMatch(List.of(encounter, overall), "fractured archive", "solo", null));
		assertSame(overall, PbTrackerPlugin.findPbrMatch(List.of(encounter, overall), "fractured archive", "1", null));
		assertNull(PbTrackerPlugin.findPbrMatch(List.of(encounter), "fractured archive", "solo", null));
	}

	@Test public void raidGroupingHasOneBaseWithEncounterChoices()
	{
		List<String> keys = List.of("Fractured Archive - Fastest Overall (solo)",
			"Fractured Archive - Ocellus - Fastest Overall (8 players)");
		assertEquals(BossGroups.Category.RAIDS, BossGroups.categorize(keys.get(0)));
		assertEquals(1, BossGroups.getRaidBases(keys).size());
		assertEquals(2, BossGroups.getRaidModes(keys, "fractured archive").size());
		assertEquals("Overall", BossGroups.getRaidModes(keys, "fractured archive").get(0).modeLabel);
		assertFalse(BossGroups.isGroupedVariant("Fractured Archive - Global - Fastest Overall (solo)"));
		assertEquals(Integer.valueOf(8360), BossIcons.spriteIdFor(keys.get(0)));
	}

	@Test public void adventureLogUsesTheSameCanonicalKeysAsTheScoreboard()
	{
		assertEquals("Fractured Archive", PbTrackerPlugin.buildKey("The Fractured Archive", "run"));
		assertEquals("Fractured Archive", PbTrackerPlugin.buildKey("The Fractured Archive", "kill"));
		assertEquals("Fractured Archive - Fastest Overall (3 players)",
			PbTrackerPlugin.buildKey("The Fractured Archive", "Overall time - (Team size: 3 player)"));
		assertEquals("Fractured Archive - Ocellus - Fastest Overall (8 players)",
			PbTrackerPlugin.buildKey("The Fractured Archive - Ocellus", "Overall time - (Team size: 8 player)"));
	}

	@Test public void scoreboardReadIsAcceptedOnlyAfterTwoIdenticalReads()
	{
		TfaScoreboard.StableReader reader = new TfaScoreboard.StableReader();
		TfaScoreboard.Scan overall = new TfaScoreboard.Scan();
		overall.rows.put("Overall", new java.util.LinkedHashMap<>(Map.of(1, 1674.6)));
		// Same label, different rows: a half-repainted tab switch.
		TfaScoreboard.Scan torn = new TfaScoreboard.Scan();
		torn.rows.put("Overall", new java.util.LinkedHashMap<>(Map.of(1, 100.2)));
		assertFalse(reader.stable(overall));
		assertFalse(reader.stable(torn));
		assertTrue(reader.stable(torn));
		reader.reset();
		assertFalse(reader.stable(torn));
	}
}
