package com.pbtracker;

import java.util.List;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SkippedPbQueueTest
{
	@Test
	public void queuesEachSkipOncePerSession()
	{
		SkippedPbQueue queue = new SkippedPbQueue();
		queue.add("Yama", 28.8, "phase_leak");
		queue.add("yama", 28.8, "phase_leak");
		queue.add("Yama", 28.8, "below_floor");

		List<SyncClient.SkippedPb> drained = queue.drain();
		assertEquals(2, drained.size());
		assertEquals("phase_leak", drained.get(0).reason);
		assertTrue(queue.isEmpty());

		// Already reported this session: not queued again after the drain.
		queue.add("Yama", 28.8, "phase_leak");
		assertTrue(queue.isEmpty());
	}
}
