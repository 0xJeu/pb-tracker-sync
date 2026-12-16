package com.pbtracker;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Waits for server stats refresh on a mode change, then a stable personal snapshot. */
final class RaidBoardCaptureGate
{
	private int mode = -1;
	private int transmit;
	private boolean awaitingServer;
	private List<String> previous;
	private List<String> delivered;
	private List<String> lastData;
	private List<String> beforeModeChange;

	boolean ready(int selectedMode, int serverTransmit, List<String> personalValues)
	{
		return ready(selectedMode, serverTransmit, personalValues, java.util.Collections.emptyList());
	}

	boolean ready(int selectedMode, int serverTransmit, List<String> personalValues, List<String> refreshMetadata)
	{
		List<String> data = new ArrayList<>(personalValues);
		data.addAll(refreshMetadata);
		List<String> snapshot = new ArrayList<>();
		snapshot.add(Integer.toString(selectedMode));
		snapshot.addAll(data);
		if (mode != selectedMode)
		{
			beforeModeChange = lastData;
			awaitingServer = mode >= 0 && Objects.equals(beforeModeChange, data);
			mode = selectedMode;
			transmit = serverTransmit;
			previous = null;
			lastData = data;
			return false;
		}
		if (awaitingServer && Objects.equals(beforeModeChange, data)) return false;
		if (awaitingServer) { awaitingServer = false; previous = null; }
		lastData = data;
		if (transmit != serverTransmit)
		{
			transmit = serverTransmit;
			awaitingServer = false;
			previous = null;
			return false;
		}
		if (awaitingServer) return false;
		if (!Objects.equals(previous, snapshot))
		{
			previous = snapshot;
			return false;
		}
		if (Objects.equals(delivered, snapshot)) return false;
		delivered = snapshot;
		return true;
	}

	void reset()
	{
		mode = -1;
		previous = null;
		delivered = null;
		awaitingServer = false;
		lastData = null;
		beforeModeChange = null;
	}
}
