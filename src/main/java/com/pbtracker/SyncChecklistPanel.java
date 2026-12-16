package com.pbtracker;

import net.runelite.client.ui.FontManager;
import javax.swing.*;
import java.awt.*;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Account-local sync history; presentation only, never initiates a sync. */
final class SyncChecklistPanel extends JPanel
{
	static final Color NOT_SYNCED = new Color(0xff, 0x84, 0x7b);
	static final Color SYNCED = new Color(0x83, 0xd6, 0x97);
	private final Content content = new Content();
	private List<SyncChecklist.Entry> currentRows = SyncChecklist.empty();
	private Map<SyncChecklist.Source, SyncRequirements.Status> requirements = SyncRequirements.unknown();
	private final java.util.Set<SyncChecklist.Source> expanded = java.util.EnumSet.noneOf(SyncChecklist.Source.class);
	private boolean loggedIn;
	private boolean accountReady;
	private int constructionLevel;
	private Boolean preciseTimingEnabled;
	private TfaSyncProgress.Snapshot tfaProgress;
	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MMM d, uuuu h:mm a");

	SyncChecklistPanel()
	{
		super(new BorderLayout());
		setBackground(PbTrackerTheme.BG);
		JScrollPane scroll = new JScrollPane(content);
		scroll.setBorder(BorderFactory.createEmptyBorder());
		scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
		scroll.getViewport().setBackground(PbTrackerTheme.BG);
		scroll.getVerticalScrollBar().setUnitIncrement(18);
		add(scroll, BorderLayout.CENTER);
		setSyncChecklist(SyncChecklist.empty(), false);
	}

	void setSyncChecklist(List<SyncChecklist.Entry> rows, boolean loggedIn)
	{
		List<SyncChecklist.Entry> snapshot = new java.util.ArrayList<>(rows);
		if (!SwingUtilities.isEventDispatchThread())
		{
			SwingUtilities.invokeLater(() -> setSyncChecklist(snapshot, loggedIn));
			return;
		}
		if (!loggedIn)
		{
			preciseTimingEnabled = null;
			tfaProgress = null;
			expanded.clear();
			if (this.loggedIn)
			{
				requirements = SyncRequirements.unknown();
				accountReady = false;
				constructionLevel = 0;
			}
		}
		this.loggedIn = loggedIn;
		currentRows = snapshot;
		render();
	}

	void setRequirements(Map<SyncChecklist.Source, SyncRequirements.Status> requirements, int constructionLevel, boolean accountReady)
	{
		Map<SyncChecklist.Source, SyncRequirements.Status> snapshot = new EnumMap<>(SyncChecklist.Source.class);
		snapshot.putAll(requirements);
		if (!SwingUtilities.isEventDispatchThread())
		{
			SwingUtilities.invokeLater(() -> setRequirements(snapshot, constructionLevel, accountReady));
			return;
		}
		this.requirements = snapshot;
		this.constructionLevel = constructionLevel;
		this.accountReady = accountReady;
		render();
	}

	void setPreciseTiming(Boolean enabled)
	{
		if (!SwingUtilities.isEventDispatchThread())
		{
			SwingUtilities.invokeLater(() -> setPreciseTiming(enabled));
			return;
		}
		if (java.util.Objects.equals(preciseTimingEnabled, enabled)) return;
		preciseTimingEnabled = enabled;
		render();
	}

	void setTfaProgress(TfaSyncProgress.Snapshot snapshot)
	{
		if (!SwingUtilities.isEventDispatchThread())
		{
			SwingUtilities.invokeLater(() -> setTfaProgress(snapshot));
			return;
		}
		tfaProgress = snapshot;
		render();
	}

	private boolean skipped(SyncChecklist.Entry entry, SyncRequirements.Status status)
	{
		boolean hasTimestamp = entry != null && entry.lastSyncedAt > 0;
		String message = entry == null ? null : entry.message;
		boolean noMessage = message == null || message.trim().isEmpty();
		return !hasTimestamp && ("No records".equals(message)
			|| (accountReady && status != null && status.access == SyncRequirements.Access.LOCKED && noMessage));
	}

	private void render()
	{
		content.removeAll();
		addText("Sync setup", PbTrackerTheme.GOLD_LIGHT, true);
		if (!loggedIn)
		{
			addText("Log in to RuneScape to see this account's sync history.", PbTrackerTheme.TEXT, false);
		}
		if (loggedIn && Boolean.FALSE.equals(preciseTimingEnabled))
		{
			addText(PreciseTimingReminder.TITLE, PbTrackerTheme.GOLD_LIGHT, true);
			addText("Required for exact scoreboard times. Rounded times cannot be synced accurately.", PbTrackerTheme.TEXT, false);
			addText(PreciseTimingReminder.INSTRUCTIONS, PbTrackerTheme.TEXT, false);
		}
		Map<SyncChecklist.Source, SyncChecklist.Entry> entries = new EnumMap<>(SyncChecklist.Source.class);
		for (SyncChecklist.Entry entry : currentRows)
		{
			if (entry != null && entry.source != null) entries.put(entry.source, entry);
		}
		if (loggedIn && tfaProgress != null)
		{
			SyncChecklist.Entry prior = entries.get(SyncChecklist.Source.TFA);
			SyncRequirements.Status access = requirements.get(SyncChecklist.Source.TFA);
			boolean locked = accountReady && access != null && access.access == SyncRequirements.Access.LOCKED
				&& (prior == null || (prior.lastSyncedAt == 0 && (prior.message == null || "No records".equals(prior.message))));
			if (!locked && !tfaProgress.complete()) entries.put(SyncChecklist.Source.TFA, new SyncChecklist.Entry(
				SyncChecklist.Source.TFA, prior == null ? 0 : prior.lastSyncedAt, tfaProgress.checkedCount + " of 9 sections checked"));
			else if (tfaProgress.complete() && tfaProgress.noRecords()) entries.put(SyncChecklist.Source.TFA,
				new SyncChecklist.Entry(SyncChecklist.Source.TFA, 0, "No records"));
		}
		int needs = 0;
		int successfulCount = 0;
		boolean allNoRecords = true;
		for (SyncChecklist.Source source : SyncChecklist.Source.values())
		{
			SyncChecklist.Entry entry = entries.get(source);
			if (entry == null || entry.lastSyncedAt > 0 || !"No records".equals(entry.message)) allNoRecords = false;
			if (entry != null && entry.lastSyncedAt > 0 && (entry.message == null || entry.message.trim().isEmpty())) successfulCount++;
			else if (!skipped(entry, requirements.get(source))) needs++;
		}
		if (loggedIn)
		{
			if (!accountReady) addText("Checking account requirements...", PbTrackerTheme.TEXT_DIM, true);
			else if (needs > 0) addText(needs == 1 ? "1 source needs syncing" : needs + " sources need syncing", NOT_SYNCED, true);
			else if (Boolean.FALSE.equals(preciseTimingEnabled)) addText("Turn on precise timing to finish setup", PbTrackerTheme.GOLD_LIGHT, true);
			else if (successfulCount > 0) addText("All up to date", SYNCED, true);
			else addText(allNoRecords ? "No personal records to sync" : "No available sources need syncing", PbTrackerTheme.TEXT_DIM, true);
		}
		for (SyncChecklist.Source source : SyncChecklist.Source.values())
		{
			if (source == SyncChecklist.Source.ADVENTURE_LOG) addText("Bulk sync (optional)", PbTrackerTheme.TEXT_DIM, true);
			else if (source == SyncChecklist.Source.COX) addText("Encounter records", PbTrackerTheme.TEXT_DIM, true);
			SyncChecklist.Entry entry = loggedIn ? entries.get(source) : null;
			boolean synced = entry != null && entry.lastSyncedAt > 0;
			String message = entry == null ? null : entry.message;
			boolean hasMessage = message != null && !message.trim().isEmpty();
			boolean successful = synced && !hasMessage;
			SyncRequirements.Status status = loggedIn ? requirements.get(source) : null;
			boolean skip = loggedIn && skipped(entry, status);
			JButton disclosure = new SourceButton(source.label);
			disclosure.setName(source.key);
			disclosure.setToolTipText(source.instruction);
			disclosure.setFont(FontManager.getRunescapeFont());
			disclosure.setBackground(PbTrackerTheme.BG);
			disclosure.setForeground(PbTrackerTheme.TEXT);
			disclosure.setBorder(BorderFactory.createEmptyBorder(2, 0, 2, 0));
			disclosure.setContentAreaFilled(false);
			disclosure.setHorizontalAlignment(SwingConstants.LEFT);
			disclosure.setMinimumSize(new Dimension(0, 22));
			disclosure.getAccessibleContext().setAccessibleName(source.label + " requirements and how to sync");
			addComponent(disclosure, true);
			if (skip)
			{
				addText("No records".equals(message) ? "No personal records yet" : "Not available for this account", PbTrackerTheme.TEXT_DIM, false);
			}
			else if (hasMessage)
			{
				addText(message, NOT_SYNCED, false);
			}
			if (synced)
			{
				java.time.ZonedDateTime time = Instant.ofEpochMilli(entry.lastSyncedAt).atZone(ZoneId.systemDefault());
				JTextArea date = addText("Synced " + DATE.format(time), successful ? SYNCED : PbTrackerTheme.TEXT, false);
				date.setToolTipText(time.format(DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss z (VV)")));
			}
			else if (!skip && !hasMessage)
			{
				addText("Not synced", NOT_SYNCED, false);
			}
			JPanel details = new JPanel(new GridBagLayout());
			details.setBackground(PbTrackerTheme.BG);
			StringBuilder copy = new StringBuilder();
			if (source == SyncChecklist.Source.TFA && loggedIn && tfaProgress != null)
			{
				copy.append("TFA section progress\n");
				for (TfaSyncProgress.Section section : tfaProgress.sections)
					copy.append("- ").append(section.name).append(": ").append(TfaProgressOverlay.status(section)).append("\n\n");
			}
			copy.append("How to sync\n");
			for (String step : SyncRequirements.steps(source)) copy.append("- ").append(step).append("\n\n");
			copy.append("\nRequirements\n");
			for (String requirement : SyncRequirements.requirements(source)) copy.append("- ").append(requirement).append("\n\n");
			if (loggedIn && status != null && status.reason != null && !status.reason.isEmpty()) copy.append(status.reason).append("\n\n");
			if (loggedIn && constructionLevel > 0 && source == SyncChecklist.Source.ADVENTURE_LOG)
				copy.append("Your Construction: ").append(constructionLevel).append("\n\n");
			JTextArea body = text(copy.toString(), PbTrackerTheme.TEXT_DIM, false);
			body.setMargin(new Insets(3, 10, 3, 2));
			GridBagConstraints bodyConstraints = new GridBagConstraints();
			bodyConstraints.weightx = 1;
			bodyConstraints.fill = GridBagConstraints.HORIZONTAL;
			details.add(body, bodyConstraints);
			details.setVisible(expanded.contains(source));
			disclosure.getAccessibleContext().setAccessibleDescription(details.isVisible() ? "Expanded" : "Collapsed");
			disclosure.setIcon(new DisclosureIcon(details.isVisible()));
			disclosure.addActionListener(event -> {
				if (!expanded.add(source)) expanded.remove(source);
				details.setVisible(expanded.contains(source));
				disclosure.getAccessibleContext().setAccessibleDescription(details.isVisible() ? "Expanded" : "Collapsed");
				disclosure.setIcon(new DisclosureIcon(details.isVisible()));
				content.revalidate();
				content.repaint();
			});
			addComponent(details, false);
		}
		JTextArea caption = addText("Supported sources only. Local sync history.", PbTrackerTheme.TEXT_DIM, true);
		caption.setToolTipText("Saved dates are not a live server check. Open a source for sync steps and requirements.");
		content.revalidate();
		content.repaint();
	}

	private JTextArea addText(String value, Color color, boolean heading)
	{
		JTextArea text = text(value, color, heading);
		addComponent(text, heading);
		return text;
	}

	private JTextArea text(String value, Color color, boolean heading)
	{
		JTextArea text = new JTextArea(value);
		text.setEditable(false);
		text.setFocusable(false);
		text.setLineWrap(true);
		text.setWrapStyleWord(true);
		text.setColumns(1);
		text.setFont(heading ? FontManager.getRunescapeBoldFont() : FontManager.getRunescapeFont());
		text.setForeground(color);
		text.setBackground(PbTrackerTheme.BG);
		return text;
	}

	private void addComponent(Component component, boolean heading)
	{
		GridBagConstraints c = new GridBagConstraints();
		c.gridx = 0;
		c.gridy = content.getComponentCount();
		c.weightx = 1;
		c.fill = GridBagConstraints.HORIZONTAL;
		c.anchor = GridBagConstraints.NORTHWEST;
		c.insets = new Insets(heading ? 8 : 1, 10, 0, 10);
		content.add(component, c);
	}

	/** Native button semantics with width-aware, wrapping source names. */
	private static final class SourceButton extends JButton
	{
		private final String label;
		private int textWidth = -1;
		SourceButton(String label) { this.label = label; }
		@Override public void setBounds(int x, int y, int width, int height)
		{
			int available = Math.max(60, width - 24);
			if (available != textWidth)
			{
				textWidth = available;
				setText("<html><div style='width:" + available + "px'>" + label + "</div></html>");
			}
			super.setBounds(x, y, width, height);
		}
		@Override public Dimension getPreferredSize()
		{
			if (textWidth < 0) setText("<html><div style='width:166px'>" + label + "</div></html>");
			return super.getPreferredSize();
		}
	}

	private static final class DisclosureIcon implements Icon
	{
		private final boolean open;
		DisclosureIcon(boolean open) { this.open = open; }
		public int getIconWidth() { return 10; }
		public int getIconHeight() { return 10; }
		public void paintIcon(Component component, Graphics graphics, int x, int y)
		{
			graphics.setColor(component.getForeground());
			if (open) { graphics.drawLine(x + 1, y + 3, x + 4, y + 6); graphics.drawLine(x + 4, y + 6, x + 7, y + 3); }
			else { graphics.drawLine(x + 3, y + 1, x + 6, y + 4); graphics.drawLine(x + 6, y + 4, x + 3, y + 7); }
		}
	}

	private static final class Content extends JPanel implements Scrollable
	{
		Content() { super(new GridBagLayout()); setBackground(PbTrackerTheme.BG); setBorder(BorderFactory.createEmptyBorder(0, 0, 14, 0)); }
		public Dimension getPreferredScrollableViewportSize() { return new Dimension(230, 600); }
		public int getScrollableUnitIncrement(Rectangle r, int orientation, int direction) { return 18; }
		public int getScrollableBlockIncrement(Rectangle r, int orientation, int direction) { return Math.max(18, r.height - 18); }
		public boolean getScrollableTracksViewportWidth() { return true; }
		public boolean getScrollableTracksViewportHeight() { return false; }
	}
}
