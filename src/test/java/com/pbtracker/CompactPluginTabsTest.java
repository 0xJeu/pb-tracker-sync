package com.pbtracker;

import java.awt.Rectangle;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import org.junit.Test;
import static org.junit.Assert.*;

public class CompactPluginTabsTest
{
	@Test public void allNavigationTabsStayVisibleOnOneRowAtSidebarWidths() throws Exception
	{
		SwingUtilities.invokeAndWait(() -> {
			CompactPluginTabs tabs = new CompactPluginTabs();
			for (String label : new String[] {"My PBs", "Search", "Bosses", "Setup"}) tabs.addTab(label, new JPanel());
			for (int width : new int[] {225, 230, 280, 320})
			{
				tabs.setSize(width, 600);
				for (int selected = 0; selected < 4; selected++)
				{
					tabs.setSelectedIndex(selected);
					tabs.doLayout();
					assertEquals(JTabbedPane.WRAP_TAB_LAYOUT, tabs.getTabLayoutPolicy());
					assertEquals(1, tabs.getTabRunCount());
					int y = tabs.getBoundsAt(0).y;
					for (int index = 0; index < 4; index++)
					{
						Rectangle bounds = tabs.getBoundsAt(index);
						assertEquals(y, bounds.y);
						assertTrue(bounds.x >= 0 && bounds.x + bounds.width <= width);
						assertTrue(tabs.getTitleAt(index), tabs.getFontMetrics(tabs.getFont()).stringWidth(tabs.getTitleAt(index)) + 6 <= bounds.width);
						assertEquals(index, tabs.indexAtLocation(bounds.x + bounds.width / 2, bounds.y + bounds.height / 2));
					}
				}
			}
		});
	}
}
