package com.pbtracker;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Display-side mirror of the backend/frontend tracked-boss allowlist. The
 * backend rejects new untracked PBs, but filtering here also keeps historical
 * rows from resurfacing in the side panel.
 */
final class TrackedBosses
{
	private static final Pattern TFA_RECORD = Pattern.compile(
		"^fractured archive(?: - (?:archive guardian|ezekiel|bork and the smorks|moia|dreadnoth the jellied|the dagon'hai|xarth|ocellus))? - fastest overall \\((?:solo|[2-8] players)\\)$"
	);
	private static final Pattern DOOM_TIMED_DELVE = Pattern.compile(
		"^doom of mokhaiotl - delve (?:[1-8]|8\\+)$"
	);

	private static final List<String> PREFIXES = List.of(
		"alchemical hydra", "amoxliatl", "araxxor", "chambers of xeric",
		"corrupted gauntlet", "gauntlet", "duke sucellus", "fortis colosseum",
		"sol heredit", "grotesque guardians", "hespori", "hueycoatl", "leviathan",
		"maggot king", "mimic", "nex", "phosani's nightmare", "nightmare",
		"phantom muspah", "royal titans", "shellbane gryphon", "theatre of blood",
		"tzhaar-ket-rak", "tzhaar fight cave", "fight caves", "tztok-jad",
		"tzkal-zuk", "inferno", "vardorvis", "vorkath", "whisperer", "yama",
		"zulrah", "tombs of amascut"
	);

	// Mirror of the backend's MIN_REASONABLE_SECONDS_BY_BOSS (backend-hono
	// src/lib/trackedBosses.ts): times below these cannot be a real full kill.
	// The backend rejects them anyway; skipping them here keeps impossible
	// times off the wire. Keep the two lists in step.
	private static final Map<String, Double> MIN_REASONABLE_SECONDS = Map.of(
		"inferno", 60.0,
		"theatre of blood", 300.0,
		"yama", 110.0,
		"phosani's nightmare", 180.0,
		"maggot king", 45.0,
		"araxxor", 36.0,
		"vardorvis (awakened)", 88.0,
		"whisperer", 71.0,
		"whisperer (awakened)", 306.0,
		"duke sucellus (awakened)", 112.0
	);

	private TrackedBosses()
	{
	}

	/** False when the time is under the boss's known floor (see MIN_REASONABLE_SECONDS). */
	static boolean isReasonableTime(String boss, double seconds)
	{
		String normalized = boss.trim().toLowerCase();
		if (normalized.startsWith("the "))
		{
			normalized = normalized.substring(4);
		}
		Double minimum = MIN_REASONABLE_SECONDS.get(normalized);
		return minimum == null || seconds >= minimum;
	}

	static boolean isTracked(String boss)
	{
		if (boss == null)
		{
			return false;
		}
		String normalized = boss.trim().toLowerCase();
		if (normalized.startsWith("the "))
		{
			normalized = normalized.substring(4);
		}
		if (normalized.startsWith("fractured archive"))
		{
			return normalized.equals("fractured archive") || TFA_RECORD.matcher(normalized).matches();
		}
		if (isDoomTimedDelve(normalized))
		{
			return true;
		}
		for (String prefix : PREFIXES)
		{
			if (normalized.startsWith(prefix))
			{
				return true;
			}
		}
		return false;
	}

	static boolean isDoomTimedDelve(String boss)
	{
		return boss != null && DOOM_TIMED_DELVE.matcher(boss.trim().toLowerCase()).matches();
	}
}
