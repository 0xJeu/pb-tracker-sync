package com.pbtracker;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Offline rendering of the production panel. No client, account, or network initialization. */
public final class SyncChecklistPreview
{
	public static void main(String[] args) throws Exception
	{
		String output = args.length > 0 && !args[0].startsWith("--") ? args[0] : null;
		boolean show = Arrays.asList(args).contains("--show");
		SwingUtilities.invokeAndWait(() -> {
			UIManager.put("TabbedPane.selected", PbTrackerTheme.PANEL);
			UIManager.put("TabbedPane.contentAreaColor", PbTrackerTheme.BG);
			UIManager.put("TabbedPane.highlight", PbTrackerTheme.PANEL_BORDER);
			UIManager.put("TabbedPane.shadow", PbTrackerTheme.PANEL_BORDER);
			UIManager.put("TabbedPane.darkShadow", PbTrackerTheme.PANEL_BORDER);
			JPanel preview = new JPanel(new BorderLayout());
			preview.setBackground(PbTrackerTheme.BG);
			JLabel banner = new JLabel("Preview only - sample statuses");
			banner.setForeground(PbTrackerTheme.GOLD_LIGHT);
			banner.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
			preview.add(banner, BorderLayout.NORTH);
			SyncChecklistPanel panel = new SyncChecklistPanel();
			List<SyncChecklist.Entry> entries = new ArrayList<>(SyncChecklist.empty());
			long demo = Instant.parse("2026-12-14T20:30:00Z").toEpochMilli();
			entries.set(0, new SyncChecklist.Entry(SyncChecklist.Source.ADVENTURE_LOG, demo, null));
			entries.set(2, new SyncChecklist.Entry(SyncChecklist.Source.TOB, demo, null));
			panel.setSyncChecklist(entries, true);
			panel.setRequirements(SyncRequirements.unknown(), 75, true);
			panel.setPreciseTiming(false);
			JTabbedPane tabs = new CompactPluginTabs();
			tabs.setBackground(PbTrackerTheme.BG);
			tabs.setForeground(PbTrackerTheme.TEXT);
			tabs.addTab("My PBs", new JPanel());
			tabs.addTab("Search", new JPanel());
			tabs.addTab("Bosses", new JPanel());
			tabs.addTab("Setup", panel);
			tabs.setSelectedComponent(panel);
			tabs.setForegroundAt(3, PbTrackerTheme.GOLD_LIGHT);
			preview.add(tabs, BorderLayout.CENTER);
			preview.setSize(280, 800);
			layoutTree(preview);
			// Wrapped text recalculates its height after the first width assignment.
			layoutTree(preview);
			if (output != null)
			{
				File file = new File(output);
				if (!file.isAbsolute()) throw new IllegalArgumentException("Image output path must be absolute");
				File parent = file.getParentFile();
				if (!parent.isDirectory() && !parent.mkdirs()) throw new IllegalStateException("Cannot create output directory");
				writeImage(preview, file);
				System.out.println("Offline sample preview: " + file);
				for (Component component : ((Container) ((JScrollPane) panel.getComponent(0)).getViewport().getView()).getComponents())
					if (component instanceof JButton && "adventureLog".equals(component.getName())) ((JButton) component).doClick();
				layoutTree(preview);
				layoutTree(preview);
				String name = file.getName().replaceFirst("(?i)\\.png$", "");
				writeImage(preview, new File(parent, name + "-details.png"));
				// The optional window, like the main screenshot, starts collapsed.
				for (Component component : ((Container) ((JScrollPane) panel.getComponent(0)).getViewport().getView()).getComponents())
					if (component instanceof JButton && "adventureLog".equals(component.getName())) ((JButton) component).doClick();
			}
			if (show)
			{
				JFrame frame = new JFrame("PB Tracker Setup - offline preview");
				frame.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
				frame.setContentPane(preview);
				frame.setSize(280, 800);
				frame.setLocationByPlatform(true);
				frame.setVisible(true);
			}
		});
	}

	static void layoutTree(Container container)
	{
		container.doLayout();
		for (Component child : container.getComponents())
			if (child instanceof Container) layoutTree((Container) child);
	}

	private static void writeImage(JPanel preview, File file)
	{
		BufferedImage image = new BufferedImage(preview.getWidth(), preview.getHeight(), BufferedImage.TYPE_INT_RGB);
		Graphics2D graphics = image.createGraphics();
		preview.printAll(graphics);
		graphics.dispose();
		try { ImageIO.write(image, "png", file); }
		catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
	}
}
