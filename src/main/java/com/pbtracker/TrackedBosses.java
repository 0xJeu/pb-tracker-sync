package com.pbtracker;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Display-side mirror of the backend/frontend tracked-boss allowlist. The
 * backend rejects new untracked PBs, but filtering here also keeps historical
 * rows from resurfacing in the side panel.
 */
final class TrackedBosses
{
	private static final Pattern TFA_RECORD = Pattern.compile(
		"^fractured archive(?: - (?:archive guardian|ezekiel|bork and the smorks|moia|dreadnoth the jellied|the dagon'hai|xarth|ocellus))? - fastest overall \\([1-8] player\\)$"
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

	private TrackedBosses()
	{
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
