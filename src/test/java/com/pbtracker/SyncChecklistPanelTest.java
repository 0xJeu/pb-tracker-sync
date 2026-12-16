package com.pbtracker;

import org.junit.Test;
import javax.swing.*;
import java.awt.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;

public class SyncChecklistPanelTest
{
	@Test public void tfaOneSyncedPageCannotClaimWholeRaidFinished() throws Exception
	{
		SwingUtilities.invokeAndWait(() -> {
			SyncChecklistPanel panel = new SyncChecklistPanel();
			List<SyncChecklist.Entry> rows = new ArrayList<>();
			for (SyncChecklist.Source source : SyncChecklist.Source.values()) rows.add(new SyncChecklist.Entry(source, 123, null));
			panel.setSyncChecklist(rows, true);
			panel.setRequirements(SyncRequirements.unknown(), 99, true);
			panel.setPreciseTiming(true);
			TfaSyncProgress progress = new TfaSyncProgress();
			progress.observe("s", java.util.Map.of("Overall", TfaProgressOverlayTest.emptySizes()));
			panel.setTfaProgress(progress.snapshot("s"));
			assertTrue(hasText(panel, "1 of 9 sections checked"));
			assertFalse(hasText(panel, "All up to date"));
			panel.setSyncChecklist(rows, false);
			assertFalse(hasText(panel, "1 of 9 sections checked"));
		});
	}

	@Test public void preciseTimingWarningHasInstructionsAndClearsWhenEnabledOrLoggedOut() throws Exception
	{
		SwingUtilities.invokeAndWait(() -> {
			SyncChecklistPanel panel = new SyncChecklistPanel();
			panel.setSyncChecklist(SyncChecklist.empty(), true);
			panel.setPreciseTiming(false);
			assertTrue(hasText(panel, PreciseTimingReminder.TITLE));
			assertTrue(hasText(panel, "1. Open Settings (Game settings) > All Settings."));
			assertTrue(hasText(panel, "2. Search \"precise\""));
			assertTrue(hasText(panel, "3. Close and reopen your scoreboard."));
			panel.setSize(230, 700);
			SyncChecklistPreview.layoutTree(panel);
			SyncChecklistPreview.layoutTree(panel);
			JScrollPane scroll = (JScrollPane) panel.getComponent(0);
			assertEquals(scroll.getViewport().getExtentSize().width, scroll.getViewport().getView().getWidth());
			panel.setPreciseTiming(true);
			assertFalse(hasText(panel, PreciseTimingReminder.TITLE));
			panel.setPreciseTiming(false);
			panel.setSyncChecklist(SyncChecklist.empty(), false);
			assertFalse(hasText(panel, PreciseTimingReminder.TITLE));
		});
	}

	@Test public void timingOffCannotClaimSetupIsAllUpToDate() throws Exception
	{
		SwingUtilities.invokeAndWait(() -> {
			SyncChecklistPanel panel = new SyncChecklistPanel();
			List<SyncChecklist.Entry> rows = new ArrayList<>();
			for (SyncChecklist.Source source : SyncChecklist.Source.values()) rows.add(new SyncChecklist.Entry(source, 123, null));
			panel.setSyncChecklist(rows, true);
			panel.setRequirements(SyncRequirements.unknown(), 99, true);
			panel.setPreciseTiming(false);
			assertFalse(hasText(panel, "All up to date"));
			assertTrue(hasText(panel, "Turn on precise timing to finish setup"));
			panel.setPreciseTiming(true);
			assertTrue(hasText(panel, "All up to date"));
		});
	}
	@Test public void expandedListsSeparateEveryCatalogItemWithDashAndBlankLine() throws Exception
	{
		SwingUtilities.invokeAndWait(() -> {
			SyncChecklistPanel panel = new SyncChecklistPanel();
			panel.setSyncChecklist(SyncChecklist.empty(), true);
			adventureButton(panel).doClick();
			String details = texts(panel).stream().map(JTextArea::getText)
				.filter(value -> value.startsWith("How to sync\n")).findFirst().get();
			StringBuilder expected = new StringBuilder("How to sync\n");
			for (String step : SyncRequirements.steps(SyncChecklist.Source.ADVENTURE_LOG))
				expected.append("- ").append(step).append("\n\n");
			expected.append("\nRequirements\n");
			for (String requirement : SyncRequirements.requirements(SyncChecklist.Source.ADVENTURE_LOG))
				expected.append("- ").append(requirement).append("\n\n");
			assertTrue(details.startsWith(expected.toString()));
			assertTrue(details.indexOf("How to sync") < details.indexOf("Requirements"));
		});
	}
	@Test public void collapsedChecklistIsCompactWithOneNeutralButtonPerSource() throws Exception
	{
		SwingUtilities.invokeAndWait(() -> {
			SyncChecklistPanel panel = new SyncChecklistPanel();
			panel.setSyncChecklist(SyncChecklist.empty(), true);
			panel.setRequirements(SyncRequirements.unknown(), 75, true);
			panel.setSize(230, 700);
			for (int pass = 0; pass < 3; pass++) SyncChecklistPreview.layoutTree(panel);
			Container content = (Container) ((JScrollPane) panel.getComponent(0)).getViewport().getView();
			int buttons = 0;
			for (Component child : content.getComponents())
			{
				if (!(child instanceof JButton)) continue;
				buttons++;
				JButton button = (JButton) child;
				assertEquals(PbTrackerTheme.TEXT, button.getForeground());
				assertEquals("Collapsed", button.getAccessibleContext().getAccessibleDescription());
				assertTrue(button.getX() + button.getWidth() <= content.getWidth());
				assertFalse(button.getText().contains("Requirements / How to sync"));
			}
			assertEquals(SyncChecklist.Source.values().length, buttons);
			assertTrue("Collapsed content should fit within 700px", content.getPreferredSize().height <= 700);
		});
	}
	@Test public void summariesSkipLockedButNeverHideFailedOrUnknownSources() throws Exception
	{
		SwingUtilities.invokeAndWait(() -> {
			SyncChecklistPanel panel = new SyncChecklistPanel();
			panel.setSyncChecklist(SyncChecklist.empty(), true);
			panel.setRequirements(SyncRequirements.unknown(), 0, false);
			assertTrue(hasText(panel, "Checking account requirements..."));
			assertFalse(hasText(panel, "All up to date"));
			java.util.Map<SyncChecklist.Source, SyncRequirements.Status> locked = locked();
			panel.setRequirements(locked, 1, true);
			assertTrue(hasText(panel, "No available sources need syncing"));
			assertFalse(hasText(panel, "No personal records to sync"));
			assertTrue(texts(panel).stream().filter(t -> t.getText().equals("Not available for this account"))
				.allMatch(t -> PbTrackerTheme.TEXT_DIM.equals(t.getForeground())));
			panel.setSyncChecklist(java.util.Collections.singletonList(new SyncChecklist.Entry(SyncChecklist.Source.COX, 0, "Upload failed")), true);
			assertTrue(hasText(panel, "1 source needs syncing"));
			assertTrue(hasText(panel, "Upload failed"));
			assertFalse(hasText(panel, "All up to date"));
			panel.setSyncChecklist(java.util.Collections.singletonList(new SyncChecklist.Entry(SyncChecklist.Source.COX, 1, null)), true);
			assertTrue(hasText(panel, "All up to date"));
			assertTrue(texts(panel).stream().anyMatch(t -> t.getText().startsWith("Synced ") && SyncChecklistPanel.SYNCED.equals(t.getForeground())));
			panel.setRequirements(SyncRequirements.unknown(), 0, true);
			assertFalse(hasText(panel, "All up to date"));
		});
	}

	@Test public void checkedNoRecordsAreSkippedWithoutGreenSuccess() throws Exception
	{
		SwingUtilities.invokeAndWait(() -> {
			SyncChecklistPanel panel = new SyncChecklistPanel();
			List<SyncChecklist.Entry> empty = new ArrayList<>();
			for (SyncChecklist.Source source : SyncChecklist.Source.values()) empty.add(new SyncChecklist.Entry(source, 0, "No records"));
			panel.setSyncChecklist(empty, true);
			panel.setRequirements(SyncRequirements.unknown(), 0, true);
			assertTrue(hasText(panel, "No personal records to sync"));
			assertTrue(hasText(panel, "No personal records yet"));
			assertFalse(hasText(panel, "All up to date"));
		});
	}

	@Test public void disclosureUsesRealButtonPreservesRefreshAndClearsOnLogout() throws Exception
	{
		SwingUtilities.invokeAndWait(() -> {
			SyncChecklistPanel panel = new SyncChecklistPanel();
			panel.setSyncChecklist(SyncChecklist.empty(), true);
			panel.setRequirements(SyncRequirements.unknown(), 75, true);
			JButton button = adventureButton(panel);
			assertTrue(button.isFocusable());
			assertEquals("Collapsed", button.getAccessibleContext().getAccessibleDescription());
			button.doClick();
			assertEquals("Expanded", button.getAccessibleContext().getAccessibleDescription());
			assertTrue(hasText(panel, "Your Construction: 75"));
			panel.setSyncChecklist(SyncChecklist.empty(), true);
			assertEquals("Expanded", adventureButton(panel).getAccessibleContext().getAccessibleDescription());
			panel.setRequirements(SyncRequirements.unknown(), 76, true);
			assertEquals("Expanded", adventureButton(panel).getAccessibleContext().getAccessibleDescription());
			panel.setSize(230, 600);
			SyncChecklistPreview.layoutTree(panel);
			SyncChecklistPreview.layoutTree(panel);
			JScrollPane scroll = (JScrollPane) panel.getComponent(0);
			assertEquals(scroll.getViewport().getExtentSize().width, scroll.getViewport().getView().getWidth());
			assertTrue(adventureButton(panel).getWidth() <= scroll.getViewport().getExtentSize().width);
			panel.setSyncChecklist(SyncChecklist.empty(), false);
			assertEquals("Collapsed", adventureButton(panel).getAccessibleContext().getAccessibleDescription());
			assertFalse(hasText(panel, "Your Construction:"));
			assertFalse(hasText(panel, "All up to date"));
		});
	}

	private static java.util.Map<SyncChecklist.Source, SyncRequirements.Status> locked()
	{
		java.util.Map<SyncChecklist.Source, SyncRequirements.Status> result = new java.util.EnumMap<>(SyncChecklist.Source.class);
		for (SyncChecklist.Source source : SyncChecklist.Source.values())
			result.put(source, new SyncRequirements.Status(SyncRequirements.Access.LOCKED, "Account requirement not met"));
		return result;
	}

	private static boolean hasText(Container root, String value)
	{
		return texts(root).stream().anyMatch(t -> t.getText().contains(value));
	}

	private static JButton adventureButton(SyncChecklistPanel panel)
	{
		Container content = (Container) ((JScrollPane) panel.getComponent(0)).getViewport().getView();
		for (Component child : content.getComponents())
			if (child instanceof JButton && "adventureLog".equals(child.getName())) return (JButton) child;
		throw new AssertionError("Adventure Log disclosure missing");
	}
	@Test public void emptyRowsAreExplicitlyRed() throws Exception
	{
		SwingUtilities.invokeAndWait(() -> {
			SyncChecklistPanel panel = new SyncChecklistPanel();
			panel.setSyncChecklist(SyncChecklist.empty(), true);
			List<JTextArea> statuses = texts(panel);
			assertEquals(SyncChecklist.Source.values().length, statuses.stream().filter(t -> "Not synced".equals(t.getText())).count());
			statuses.stream().filter(t -> "Not synced".equals(t.getText()))
				.forEach(t -> assertEquals(SyncChecklistPanel.NOT_SYNCED, t.getForeground()));
		});
	}

	@Test public void successKeepsDateAndZoneWhenPending() throws Exception
	{
		SwingUtilities.invokeAndWait(() -> {
			SyncChecklistPanel panel = new SyncChecklistPanel();
			panel.setSyncChecklist(java.util.Collections.singletonList(new SyncChecklist.Entry(
				SyncChecklist.Source.COX, Instant.parse("2026-12-14T20:30:00Z").toEpochMilli(), "Upload pending")), true);
			assertTrue(texts(panel).stream().anyMatch(t -> t.getText().equals("Upload pending")));
			JTextArea date = texts(panel).stream().filter(t -> t.getText().startsWith("Synced ")).findFirst().get();
			assertTrue(date.getText().contains("2026"));
			assertTrue(date.getText().matches("(?s).*\\d+:\\d{2} [AP]M"));
			assertTrue(date.getToolTipText().contains(java.time.ZoneId.systemDefault().getId()));
			assertNotEquals(SyncChecklistPanel.SYNCED, date.getForeground());
		});
	}

	@Test public void onlyConfirmedStatusIsGreenAndSourceButtonsStayNeutral() throws Exception
	{
		SwingUtilities.invokeAndWait(() -> {
			SyncChecklistPanel panel = new SyncChecklistPanel();
			for (String message : new String[] {null, "", "  ", "Upload failed"})
			{
				panel.setSyncChecklist(java.util.Collections.singletonList(new SyncChecklist.Entry(
					SyncChecklist.Source.TFA, Instant.parse("2026-12-14T20:30:00Z").toEpochMilli(), message)), true);
				boolean success = message == null || message.trim().isEmpty();
				for (JTextArea text : texts(panel))
				{
					if (text.getText().startsWith("Synced "))
						assertEquals(success, SyncChecklistPanel.SYNCED.equals(text.getForeground()));
				}
				assertEquals(PbTrackerTheme.TEXT, adventureButton(panel).getForeground());
			}
		});
	}

	@Test public void loggedOutHidesPreviousAccountHistoryAndFitsNarrowViewport() throws Exception
	{
		SwingUtilities.invokeAndWait(() -> {
			SyncChecklistPanel panel = new SyncChecklistPanel();
			panel.setSyncChecklist(java.util.Collections.singletonList(new SyncChecklist.Entry(SyncChecklist.Source.COX, 1, "Private account message")), false);
			panel.setSize(230, 600);
			SyncChecklistPreview.layoutTree(panel);
			SyncChecklistPreview.layoutTree(panel);
			assertTrue(texts(panel).stream().anyMatch(t -> t.getText().startsWith("Log in to RuneScape")));
			assertFalse(texts(panel).stream().anyMatch(t -> t.getText().contains("Private account") || t.getText().startsWith("Synced ")));
			JScrollPane scroll = (JScrollPane) panel.getComponent(0);
			assertFalse(scroll.getHorizontalScrollBar().isVisible());
			assertEquals(scroll.getViewport().getExtentSize().width, scroll.getViewport().getView().getWidth());
			for (JTextArea text : texts(panel))
			{
				assertTrue(text.getLineWrap());
				assertTrue(text.getX() + text.getWidth() <= scroll.getViewport().getView().getWidth());
			}
		});
	}

	private static List<JTextArea> texts(Container root)
	{
		List<JTextArea> result = new ArrayList<>();
		for (Component child : root.getComponents())
		{
			if (child instanceof JTextArea) result.add((JTextArea) child);
			else if (child instanceof Container) result.addAll(texts((Container) child));
		}
		return result;
	}
}
