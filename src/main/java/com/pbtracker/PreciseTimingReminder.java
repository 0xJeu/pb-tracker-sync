package com.pbtracker;

/** Advisory only: never changes the player's setting or infers a rounded PB. */
final class PreciseTimingReminder
{
	// RuneLite gameval VarbitID.OPTION_PRECISE_TIMING.
	static final int VARBIT = 11866;
	static final String TITLE = "Enable precise timing";
	static final String INSTRUCTIONS = "1. Open Settings (Game settings) > All Settings.\n\n"
		+ "2. Search \"precise\" and turn on Enable precise timing.\n\n"
		+ "3. Close and reopen your scoreboard.";
	static final String CHAT = "[PB Tracker] Precise timing is off. For exact scoreboard PBs, open Settings (Game settings) > All Settings, "
		+ "search 'precise', turn on Enable precise timing, then reopen your scoreboard.";
	private String scope;
	private boolean warned;

	boolean shouldWarn(String scope, Boolean enabled)
	{
		if (scope == null || enabled == null) return false;
		if (!scope.equals(this.scope))
		{
			this.scope = scope;
			warned = false;
		}
		if (enabled || warned) return false;
		warned = true;
		return true;
	}

	void reset()
	{
		scope = null;
		warned = false;
	}
}
