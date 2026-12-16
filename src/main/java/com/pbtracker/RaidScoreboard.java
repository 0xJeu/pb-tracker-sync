package com.pbtracker;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure personal-column reader. Caller must stabilize the selected tab before capture. */
final class RaidScoreboard
{
	// Official InterfaceID ToBScoreboard/ToAScoreboard and VarbitID scoreboard tabs.
	// Personal overall/room occupy the first two of each four-child team block;
	// the following two children are GLOBAL records and must never be read here.
	// Official cs2 scoreboard_tab_update: 0 normal, 1 entry, 2 hard/expert.
	enum Board
	{
		TOB(363, 12270, 47, 5), TOA(775, 14320, 53, 8);
		final int group, varbit, firstPersonal, maxSize;
		Board(int group, int varbit, int firstPersonal, int maxSize)
		{
			this.group = group; this.varbit = varbit;
			this.firstPersonal = firstPersonal; this.maxSize = maxSize;
		}
	}

	static final class Result
	{
		final Map<String, Double> pbs;
		final boolean confirmedEmpty;
		private Result(Map<String, Double> pbs, boolean confirmedEmpty)
		{
			this.pbs = Collections.unmodifiableMap(new LinkedHashMap<>(pbs));
			this.confirmedEmpty = confirmedEmpty;
		}
	}

	private static final Pattern PRECISE = Pattern.compile("^(?:(\\d+):([0-5]\\d)|(\\d+)):([0-5]\\d)\\.(\\d+)$");
	private RaidScoreboard() { }

	static int personalOverallComponent(Board board, int size)
	{
		Objects.requireNonNull(board, "board");
		if (size < 1 || size > board.maxSize) throw new IllegalArgumentException("Invalid team size");
		return (board.group << 16) | (board.firstPersonal + 4 * (size - 1));
	}

	static int personalRoomComponent(Board board, int size)
	{
		return personalOverallComponent(board, size) + 1;
	}

	static Result parse(Board board, int mode, List<String> overall, List<String> room)
	{
		Objects.requireNonNull(board, "board");
		if (mode < 0 || mode > 2 || overall == null || room == null
			|| overall.size() != board.maxSize || room.size() != board.maxSize)
			return new Result(Map.of(), false);
		Map<String, Double> pbs = new LinkedHashMap<>();
		boolean empty = true;
		for (int i = 0; i < board.maxSize; i++)
		{
			String[] values = {overall.get(i), room.get(i)};
			for (int column = 0; column < values.length; column++)
			{
				String value = values[column] == null ? null : values[column].trim();
				if (!"-".equals(value)) empty = false;
				Double seconds = seconds(value);
				if (seconds != null) pbs.put(key(board, mode, i + 1, column == 0), seconds);
			}
		}
		return new Result(pbs, empty);
	}

	private static Double seconds(String value)
	{
		if (value == null) return null;
		Matcher match = PRECISE.matcher(value);
		if (!match.matches()) return null;
		try
		{
			double minutes = Double.parseDouble(match.group(1) == null ? match.group(3) : match.group(2));
			double hours = match.group(1) == null ? 0 : Double.parseDouble(match.group(1));
			double seconds = hours * 3600 + minutes * 60 + Double.parseDouble(match.group(4) + "." + match.group(5));
			return Double.isFinite(seconds) && seconds > 0 ? seconds : null;
		}
		catch (NumberFormatException ignored) { return null; }
	}

	private static String key(Board board, int mode, int size, boolean overall)
	{
		String variant = mode == 0 ? "" : mode == 1 ? " - Entry" : board == Board.TOB ? " - Hard" : " - Expert";
		String team = board == Board.TOA && size == 1 ? "solo" : size + " player";
		if (board == Board.TOB && mode != 0) team += mode == 1 ? " entry mode" : " hard mode";
		return (board == Board.TOB ? "Theatre of Blood" : "Tombs of Amascut") + variant
			+ " - Fastest " + (overall ? "Overall" : "Room") + " (" + team + ")";
	}
}
