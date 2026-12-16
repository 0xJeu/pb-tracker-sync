package com.pbtracker;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

public class RaidScoreboardTest
{
	private static List<String> values(RaidScoreboard.Board board, String value)
	{
		return new ArrayList<>(Collections.nCopies(board.maxSize, value));
	}

	@Test public void everyModeSizeAndColumnHasDistinctCanonicalKey()
	{
		for (RaidScoreboard.Board board : RaidScoreboard.Board.values())
		{
			Set<String> keys = new HashSet<>();
			for (int mode = 0; mode < 3; mode++)
			{
				RaidScoreboard.Result result = RaidScoreboard.parse(board, mode, values(board, "18:34.60"), values(board, "1:02:03.00"));
				assertEquals(board.maxSize * 2, result.pbs.size());
				assertFalse(result.confirmedEmpty);
				for (int size = 1; size <= board.maxSize; size++)
				{
					String heading = board == RaidScoreboard.Board.TOB ? "Theatre of Blood" : "Tombs of Amascut";
					if (mode != 0) heading += mode == 1 ? " - Entry" : board == RaidScoreboard.Board.TOB ? " - Hard" : " - Expert";
					String team = board == RaidScoreboard.Board.TOA && size == 1 ? "solo" : size + " player";
					if (board == RaidScoreboard.Board.TOB && mode != 0) team += mode == 1 ? " entry mode" : " hard mode";
					assertEquals(1114.6, result.pbs.get(heading + " - Fastest Overall (" + team + ")"), 1e-9);
					assertEquals(3723, result.pbs.get(heading + " - Fastest Room (" + team + ")"), 1e-9);
				}
				keys.addAll(result.pbs.keySet());
			}
			assertEquals(board.maxSize * 6, keys.size());
		}
	}

	@Test public void onlyCompleteAllDashCanConfirmEmpty()
	{
		for (RaidScoreboard.Board board : RaidScoreboard.Board.values())
		{
			List<String> dash = values(board, "-");
			assertTrue(RaidScoreboard.parse(board, 0, dash, dash).confirmedEmpty);
			for (String invalid : new String[]{null, "", "unknown", "1:99.20", "1:60:00.00", "18:34", "0:00.00", "-1:00.20", "NaN"})
			{
				List<String> overall = values(board, "-"); overall.set(0, invalid);
				RaidScoreboard.Result result = RaidScoreboard.parse(board, 0, overall, dash);
				assertFalse(result.confirmedEmpty); assertTrue(result.pbs.isEmpty());
			}
			for (int mode : new int[]{-1, 3}) assertFalse(RaidScoreboard.parse(board, mode, dash, dash).confirmedEmpty);
			assertFalse(RaidScoreboard.parse(board, 0, dash.subList(1, dash.size()), dash).confirmedEmpty);
			assertFalse(RaidScoreboard.parse(board, 0, dash, null).confirmedEmpty);
			List<String> mixed = values(board, "-"); mixed.set(0, "0:00.01"); mixed.set(1, "bad");
			RaidScoreboard.Result result = RaidScoreboard.parse(board, 0, mixed, dash);
			assertEquals(1, result.pbs.size()); assertFalse(result.confirmedEmpty);
			try { result.pbs.clear(); fail(); } catch (UnsupportedOperationException expected) { }
		}
	}

	@Test public void componentIdsNeverSelectGlobalColumnsAndRejectOutOfBounds()
	{
		for (RaidScoreboard.Board board : RaidScoreboard.Board.values())
		{
			for (int size = 1; size <= board.maxSize; size++)
			{
				int overall = RaidScoreboard.personalOverallComponent(board, size);
				assertEquals(board.group, overall >>> 16);
				assertEquals(board.firstPersonal + 4 * (size - 1), overall & 65535);
				assertEquals(overall + 1, RaidScoreboard.personalRoomComponent(board, size));
			}
			for (int size : new int[]{0, board.maxSize + 1})
				try { RaidScoreboard.personalRoomComponent(board, size); fail(); } catch (IllegalArgumentException expected) { }
		}
	}
}
