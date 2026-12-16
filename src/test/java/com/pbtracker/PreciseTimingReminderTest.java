package com.pbtracker;

import org.junit.Test;
import static org.junit.Assert.*;

public class PreciseTimingReminderTest
{
	@Test public void disabledSettingWarnsOnceNotEveryPollOrWorldHop()
	{
		PreciseTimingReminder reminder = new PreciseTimingReminder();
		assertTrue(reminder.shouldWarn("account|server|session", false));
		assertFalse(reminder.shouldWarn("account|server|session", false));
		assertFalse(reminder.shouldWarn("account|server|session", true));
		assertFalse(reminder.shouldWarn("account|server|session", false));
	}

	@Test public void unknownAndEnabledNeverConsumeFirstReminder()
	{
		PreciseTimingReminder reminder = new PreciseTimingReminder();
		assertFalse(reminder.shouldWarn(null, false));
		assertFalse(reminder.shouldWarn("a", null));
		assertFalse(reminder.shouldWarn("a", true));
		assertTrue(reminder.shouldWarn("a", false));
	}

	@Test public void newAccountAndNewLoginHaveIndependentReminders()
	{
		PreciseTimingReminder reminder = new PreciseTimingReminder();
		assertTrue(reminder.shouldWarn("a", false));
		assertTrue(reminder.shouldWarn("b", false));
		reminder.reset();
		assertTrue(reminder.shouldWarn("b", false));
	}
}
