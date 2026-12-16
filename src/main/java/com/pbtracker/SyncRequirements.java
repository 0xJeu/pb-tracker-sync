package com.pbtracker;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.runelite.api.Quest;
import net.runelite.api.QuestState;

/** Local guidance only. These checks never prevent a valid personal PB upload. */
final class SyncRequirements
{
	private SyncRequirements() {}
	enum Access { UNKNOWN, AVAILABLE, LOCKED }
	static final class Status
	{
		final Access access;
		final String reason;
		Status(Access access, String reason) { this.access = access; this.reason = reason; }
		@Override public boolean equals(Object other)
		{
			return other instanceof Status && access == ((Status) other).access && Objects.equals(reason, ((Status) other).reason);
		}
		@Override public int hashCode() { return Objects.hash(access, reason); }
	}

	static Map<SyncChecklist.Source, Status> unknown()
	{
		Map<SyncChecklist.Source, Status> result = new EnumMap<>(SyncChecklist.Source.class);
		for (SyncChecklist.Source source : SyncChecklist.Source.values())
			result.put(source, new Status(Access.UNKNOWN, "Account requirements have not been checked yet."));
		return Collections.unmodifiableMap(result);
	}

	static Map<SyncChecklist.Source, Status> evaluate(int construction, Map<Quest, QuestState> quests, boolean specialWorld)
	{
		Map<SyncChecklist.Source, Status> result = new EnumMap<>(unknown());
		if (construction <= 0 || specialWorld) return Collections.unmodifiableMap(result);
		for (SyncChecklist.Source source : List.of(SyncChecklist.Source.ADVENTURE_LOG, SyncChecklist.Source.COX))
		{
			// The room needs 80 (stew +5); the furniture needs 83 (stew +5,
			// crystal saw +3). Do not mistake 83 build level for unboosted access.
			result.put(source, construction < 75
				? new Status(Access.LOCKED, "This collector needs your own Adventure Log. Standard boosted building starts at 75 Construction; the normal log build level is 83.")
				: new Status(Access.UNKNOWN, "Construction alone does not prove the log is built. Open your own Adventure Log > Counters to check."));
		}
		gateFinished(result, SyncChecklist.Source.TOB, quests, Quest.PRIEST_IN_PERIL, "Priest in Peril", true);
		gateFinished(result, SyncChecklist.Source.TOA, quests, Quest.BENEATH_CURSED_SANDS, "Beneath Cursed Sands", true);
		gateFinished(result, SyncChecklist.Source.TFA, quests, Quest.WHILE_GUTHIX_SLEEPS, "While Guthix Sleeps", true);
		gateFinished(result, SyncChecklist.Source.DOOM, quests, Quest.THE_FINAL_DAWN, "The Final Dawn", true);
		QuestState dt2 = quests.get(Quest.DESERT_TREASURE_II__THE_FALLEN_EMPIRE);
		for (SyncChecklist.Source source : List.of(SyncChecklist.Source.DUKE, SyncChecklist.Source.LEVIATHAN, SyncChecklist.Source.VARDORVIS, SyncChecklist.Source.WHISPERER))
		{
			if (dt2 == QuestState.NOT_STARTED) result.put(source, new Status(Access.LOCKED, "Desert Treasure II has not been started."));
			else if (dt2 == QuestState.IN_PROGRESS) result.put(source, new Status(Access.UNKNOWN, "Boss access depends on your progress in Desert Treasure II. A valid recorded PB can still sync."));
			else if (dt2 == QuestState.FINISHED) result.put(source, new Status(Access.AVAILABLE, "Desert Treasure II complete. Normal and awakened records are read separately."));
		}
		return Collections.unmodifiableMap(result);
	}

	private static void gateFinished(Map<SyncChecklist.Source, Status> result, SyncChecklist.Source source,
		Map<Quest, QuestState> quests, Quest quest, String label, boolean availableWhenComplete)
	{
		QuestState state = quests.get(quest);
		if (state == null) return; // Missing/unloaded data must not become a lock.
		if (state != QuestState.FINISHED) result.put(source, new Status(Access.LOCKED, "Complete " + label + " to unlock this encounter."));
		else if (availableWhenComplete) result.put(source, new Status(Access.AVAILABLE, label + " complete. Open the personal-record source to check your times."));
	}

	static List<String> requirements(SyncChecklist.Source source)
	{
		switch (source)
		{
			case ADVENTURE_LOG:
				return List.of("Your own player-owned house and an Achievement Gallery.",
					"Achievement Gallery: 80 Construction (boostable); room costs 200,000 coins.",
					"Mahogany adventure log: 83 Construction (boostable). Gilded/marble upgrades are not needed.",
					"Materials: 3 mahogany planks, 2 papyrus, 1 enchanted gem. Bring a hammer and saw.",
					"Standard boost route: 75 base Construction with a +5 stew for the room, plus a crystal saw's +3 for the log. The saw does not boost room construction.",
					"Once built, a lower current/boosted level does not stop you reading the log. Level alone does not verify that your house contains it.",
					"Do not borrow a friend's log for syncing: it shows the house owner's records, not yours.");
			case COX: return List.of("Reach Mount Quidamortem in Great Kourend.", "Personal CoX records currently need your own Adventure Log. The outdoor Challenge Mode board shows global scores, not your PBs.");
			case TOB: return List.of("Complete Priest in Peril to reach Morytania/Ver Sinhaza.", "No Adventure Log or Construction level is needed for its scoreboard.", "A Night at the Theatre completion is not required for raid entry.");
			case TOA: return List.of("Complete Beneath Cursed Sands to enter the Tombs.", "No Adventure Log or Construction level is needed for its scoreboard.");
			case TFA: return List.of("Complete While Guthix Sleeps and follow The Fractured Archive introductory miniquest into the lobby.", "Have a personal completion recorded for the section and team size you want to sync.", "Practice completion counts, global times and daily records are not personal PBs.");
			case DOOM: return List.of("Complete The Final Dawn to challenge Doom of Mokhaiotl.", "Have a personal timed delve record. Use the game's precise timing display; rounded whole seconds are skipped.");
			default: return List.of("Reach this boss during Desert Treasure II. Post-quest rematches require quest completion.", "Awakened fights require quest completion and an awakener's orb. Reading an existing awakened PB does not require an orb.");
		}
	}

	static List<String> steps(SyncChecklist.Source source)
	{
		if (source == SyncChecklist.Source.ADVENTURE_LOG)
			return List.of("Build the log in the Adventure log space of your Achievement Gallery.", "Read your own log and select Counters.", "Leave it open a few game ticks. Green appears only after saved records are verified on the server.");
		if (source == SyncChecklist.Source.COX)
			return List.of("Read your own Adventure Log > Counters for personal CoX records.", "Do not use the outdoor global Challenge Mode scores as personal records.");
		if (source == SyncChecklist.Source.TOB)
			return List.of("Read the scoreboard beside the Theatre entrance in Ver Sinhaza.", "Visit Entry, Normal and Hard tabs that contain your Personal times.", "Keep each tab open a few ticks. Use precise timing; the new direct reader still needs in-game verification.");
		if (source == SyncChecklist.Source.TOA)
			return List.of("Read the scoreboard in the Tombs lobby at Jaltevas Pyramid.", "Visit Entry, Normal and Expert tabs that contain your Personal times.", "Keep each tab open a few ticks. Use precise timing; the new direct reader still needs in-game verification.");
		if (source == SyncChecklist.Source.TFA)
			return List.of("Read Alliance records in the TFA lobby (Alliance Log window).", "Open Overall and each encounter tab yourself. The plugin never clicks tabs or requests game actions for you.", "Loaded team sizes 1-8 are read automatically without scrolling. Keep each tab open for a few ticks. A dash counts as checked: you do not need a completion at every team size.", "Watch the on-screen guide. A section is checked only after all eight rows are read and recorded times are verified as saved. No records is shown only for eight explicit empty rows.");
		if (source == SyncChecklist.Source.DOOM)
			return List.of("Read the Doom scoreboard at the Ruins of Mokhaiotl.", "Leave your Personal delve times open a few ticks.");
		return List.of("Open the scoreboard at the " + source.label + " lair.", "Check Normal and Awakened views if you have times in both.", "Leave it open a few ticks. Enable Auto-sync, or use Sync all PBs now after reading it.");
	}
}
