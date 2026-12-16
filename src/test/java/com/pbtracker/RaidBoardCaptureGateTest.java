package com.pbtracker;

import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class RaidBoardCaptureGateTest
{
	@Test public void initialStableSnapshotThenDuplicateSuppression()
	{
		RaidBoardCaptureGate gate = new RaidBoardCaptureGate();
		List<String> data = List.of("20:00.60");
		assertFalse(gate.ready(0, 1, data));
		assertFalse(gate.ready(0, 1, data));
		assertTrue(gate.ready(0, 1, data));
		assertFalse(gate.ready(0, 1, data));
	}

	@Test public void modeChangeCannotRelabelOldDataBeforeServerRefresh()
	{
		RaidBoardCaptureGate gate = new RaidBoardCaptureGate();
		List<String> data = List.of("20:00.60");
		gate.ready(0, 1, data); gate.ready(0, 1, data); assertTrue(gate.ready(0, 1, data));
		for (int i = 0; i < 10; i++) assertFalse(gate.ready(1, 1, data));
		assertFalse(gate.ready(1, 2, data));
		assertFalse(gate.ready(1, 2, data)); // A local varbit change is not data freshness.
		List<String> fresh = List.of("21:00.60");
		assertFalse(gate.ready(1, 2, fresh));
		assertFalse(gate.ready(1, 2, fresh));
		assertTrue(gate.ready(1, 2, fresh));
	}

	@Test public void identicalPersonalTimesNeedFreshMetadataAcrossModes()
	{
		RaidBoardCaptureGate gate = new RaidBoardCaptureGate();
		List<String> personal = List.of("-");
		gate.ready(0, 1, personal, List.of("global-normal"));
		gate.ready(0, 1, personal, List.of("global-normal"));
		assertTrue(gate.ready(0, 1, personal, List.of("global-normal")));
		assertFalse(gate.ready(1, 2, personal, List.of("global-normal")));
		assertFalse(gate.ready(1, 2, personal, List.of("global-normal")));
		assertFalse(gate.ready(1, 2, personal, List.of("global-entry")));
		assertTrue(gate.ready(1, 2, personal, List.of("global-entry")));
	}

	@Test public void simultaneousModeAndServerChangeStillWaitsForStableCells()
	{
		RaidBoardCaptureGate gate = new RaidBoardCaptureGate();
		gate.ready(0, 1, List.of("1:00.60"));
		assertFalse(gate.ready(2, 2, List.of("1:00.60")));
		assertFalse(gate.ready(2, 2, List.of("2:00.60")));
		assertTrue(gate.ready(2, 2, List.of("2:00.60")));
		gate.reset();
		assertFalse(gate.ready(2, 2, List.of("2:00.60")));
		assertFalse(gate.ready(2, 2, List.of("2:00.60")));
		assertTrue(gate.ready(2, 2, List.of("2:00.60")));
	}
}
