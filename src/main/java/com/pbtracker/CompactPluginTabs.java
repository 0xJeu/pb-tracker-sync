package com.pbtracker;

import java.awt.FontMetrics;
import java.awt.Insets;
import javax.swing.JTabbedPane;
import javax.swing.plaf.basic.BasicTabbedPaneUI;
import net.runelite.client.ui.FontManager;

/** Four visible, equally sized navigation targets at RuneLite's narrow sidebar width. */
final class CompactPluginTabs extends JTabbedPane
{
	CompactPluginTabs()
	{
		super(TOP, WRAP_TAB_LAYOUT);
		setFont(FontManager.getRunescapeSmallFont());
		setBackground(PbTrackerTheme.BG);
		setForeground(PbTrackerTheme.TEXT);
	}

	@Override public void updateUI()
	{
		setUI(new BasicTabbedPaneUI()
		{
			@Override protected Insets getTabInsets(int placement, int index) { return new Insets(4, 3, 4, 3); }
			@Override protected Insets getTabAreaInsets(int placement) { return new Insets(0, 0, 0, 0); }
			@Override protected Insets getSelectedTabPadInsets(int placement) { return new Insets(0, 0, 0, 0); }
			@Override protected int calculateTabWidth(int placement, int index, FontMetrics metrics)
			{
				Insets insets = tabPane.getInsets();
				return Math.max(1, (tabPane.getWidth() - insets.left - insets.right) / Math.max(1, tabPane.getTabCount()));
			}
		});
	}
}
