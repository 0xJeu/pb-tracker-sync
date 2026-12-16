package com.pbtracker;

import java.util.EnumMap;
import java.util.Map;
import net.runelite.api.Quest;
import net.runelite.api.QuestState;
import org.junit.Test;
import static org.junit.Assert.*;

public class SyncRequirementsTest
{
	@Test public void malformedAndWrappedCounterValuesRemainUnresolvedNotEmpty()
	{
		java.util.regex.Matcher valid = PbTrackerPlugin.matchCounterRecord("Fastest Room time - (Team size: 3 player): 18:34.60");
		assertNotNull(valid);
		assertEquals("18:34.60", valid.group("value"));
		assertEquals("Room time - (Team size: 3 player)", valid.group("descriptor"));
		java.util.regex.Matcher invalid = PbTrackerPlugin.matchCounterRecord("Fastest kill: invalid");
		assertNotNull(invalid);
		assertEquals("invalid", invalid.group("value"));
		assertNotNull(PbTrackerPlugin.matchCounterRecord("Fastest kill:"));
		assertNull(PbTrackerPlugin.matchCounterRecord("Boss kill log"));
	}

	@Test public void absentRaidSectionsAndInvalidTimesAreNotDeclaredEmpty()
	{
		String cox = "Chambers of Xeric - Fastest Overall (1 player)";
		assertEquals(java.util.Set.of(SyncChecklist.Source.COX), PbTrackerPlugin.verifiedEmptyRaids(Map.of(cox, "-")));
		assertFalse(PbTrackerPlugin.verifiedEmptyRaids(Map.of(cox, "-")).contains(SyncChecklist.Source.TFA));
		assertTrue(PbTrackerPlugin.verifiedEmptyRaids(Map.of(cox, "1:99")).isEmpty());
		assertTrue(PbTrackerPlugin.verifiedEmptyRaids(Map.of(cox, "-", "Chambers of Xeric - Fastest Overall (2 player)", "20:00.60")).isEmpty());
	}

	@Test public void unloadedAndSpecialWorldAccountsAreNeverGuessedLocked()
	{
		for (SyncRequirements.Status status : SyncRequirements.evaluate(0, Map.of(), false).values())
			assertEquals(SyncRequirements.Access.UNKNOWN, status.access);
		for (SyncRequirements.Status status : SyncRequirements.evaluate(1, Map.of(), true).values())
			assertEquals(SyncRequirements.Access.UNKNOWN, status.access);
	}

	@Test public void boostedBuildingIsNotMistakenForAnUnboosted83Requirement()
	{
		assertEquals(SyncRequirements.Access.LOCKED, SyncRequirements.evaluate(74, Map.of(), false).get(SyncChecklist.Source.ADVENTURE_LOG).access);
		for (int level : new int[] {75, 80, 83, 99})
		{
			SyncRequirements.Status log = SyncRequirements.evaluate(level, Map.of(), false).get(SyncChecklist.Source.ADVENTURE_LOG);
			assertEquals(SyncRequirements.Access.UNKNOWN, log.access);
			assertTrue(log.reason.contains("does not prove"));
		}
	}

	@Test public void knownQuestGatesAndMidQuestDt2AreDistinguished()
	{
		Map<Quest, QuestState> quests = new EnumMap<>(Quest.class);
		quests.put(Quest.BENEATH_CURSED_SANDS, QuestState.IN_PROGRESS);
		quests.put(Quest.PRIEST_IN_PERIL, QuestState.FINISHED);
		quests.put(Quest.THE_FINAL_DAWN, QuestState.NOT_STARTED);
		quests.put(Quest.WHILE_GUTHIX_SLEEPS, QuestState.FINISHED);
		quests.put(Quest.DESERT_TREASURE_II__THE_FALLEN_EMPIRE, QuestState.IN_PROGRESS);
		Map<SyncChecklist.Source, SyncRequirements.Status> result = SyncRequirements.evaluate(99, quests, false);
		// ToB/ToA personal records come from the Adventure Log (no direct board reader).
		assertEquals(SyncRequirements.Access.UNKNOWN, result.get(SyncChecklist.Source.TOA).access);
		assertEquals(SyncRequirements.Access.UNKNOWN, result.get(SyncChecklist.Source.TOB).access);
		assertEquals(SyncRequirements.Access.LOCKED, SyncRequirements.evaluate(70, quests, false).get(SyncChecklist.Source.TOB).access);
		assertEquals(SyncRequirements.Access.LOCKED, result.get(SyncChecklist.Source.DOOM).access);
		assertEquals(SyncRequirements.Access.AVAILABLE, result.get(SyncChecklist.Source.TFA).access);
		assertEquals(SyncRequirements.Access.UNKNOWN, result.get(SyncChecklist.Source.DUKE).access);
		quests.put(Quest.DESERT_TREASURE_II__THE_FALLEN_EMPIRE, QuestState.FINISHED);
		assertEquals(SyncRequirements.Access.AVAILABLE, SyncRequirements.evaluate(99, quests, false).get(SyncChecklist.Source.DUKE).access);
	}

	@Test public void everyListedSourceHasRequirementsAndARealSyncInstruction()
	{
		for (SyncChecklist.Source source : SyncChecklist.Source.values())
		{
			assertFalse(source.label, SyncRequirements.requirements(source).isEmpty());
			assertFalse(source.label, SyncRequirements.steps(source).isEmpty());
		}
		String log = String.join(" ", SyncRequirements.requirements(SyncChecklist.Source.ADVENTURE_LOG));
		assertTrue(log.contains("83 Construction"));
		assertTrue(log.contains("3 mahogany planks, 2 papyrus, 1 enchanted gem"));
		assertTrue(log.contains("house owner's records"));
		assertTrue(String.join(" ", SyncRequirements.steps(SyncChecklist.Source.ADVENTURE_LOG)).contains("Counters"));
	}
}
