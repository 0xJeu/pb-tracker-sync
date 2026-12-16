package com.pbtracker;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class BossesTabTest
{
	@Test
	public void refreshesOpenRaidWithoutReloadingSelection() throws Exception
	{
		javax.swing.SwingUtilities.invokeAndWait(() ->
		{
			try
			{
				SyncClient client = new SyncClient(null, new com.google.gson.Gson(), null)
				{
					@Override
					java.util.List<LeaderboardRow> getLeaderboard(String boss, int limit, String highlight)
					{
						return java.util.List.of();
					}
				};
				BossesTab tab = new BossesTab(client, null, name -> { });
				String overall = "fractured archive - fastest overall (1 player)";
				String guardian = "fractured archive - archive guardian - fastest overall (2 player)";
				tab.setBosses(java.util.List.of(overall, guardian));
				java.lang.reflect.Field pickerField = BossesTab.class.getDeclaredField("pickerList");
				pickerField.setAccessible(true);
				((javax.swing.JList<?>) pickerField.get(tab)).setSelectedIndex(0);
				java.lang.reflect.Field drill = BossesTab.class.getDeclaredField("drillDownPanel");
				drill.setAccessible(true);
				javax.swing.JPanel panel = (javax.swing.JPanel) drill.get(tab);
				javax.swing.JComboBox<?> initial = (javax.swing.JComboBox<?>)
					((javax.swing.JPanel) panel.getComponent(0)).getComponent(0);
				assertEquals(2, initial.getItemCount());
				initial.setSelectedItem("Archive Guardian");
				java.lang.reflect.Field generation = BossesTab.class.getDeclaredField("leaderboardRequestGeneration");
				generation.setAccessible(true);
				long before = generation.getLong(tab);
				tab.setBosses(java.util.List.of(overall,
					guardian,
					"fractured archive - ocellus - fastest overall (1 player)"));
				javax.swing.JComboBox<?> refreshed = (javax.swing.JComboBox<?>)
					((javax.swing.JPanel) panel.getComponent(0)).getComponent(0);
				assertEquals(3, refreshed.getItemCount());
				assertEquals("Archive Guardian", refreshed.getSelectedItem());
				assertEquals(before, generation.getLong(tab));
				java.lang.reflect.Field variant = BossesTab.class.getDeclaredField("activeVariant");
				variant.setAccessible(true);
				assertEquals(guardian, variant.get(tab));
				java.util.List<String> all = new java.util.ArrayList<>(java.util.List.of(overall, guardian));
				for (String encounter : java.util.List.of("ezekiel", "bork and the smorks", "moia",
					"dreadnoth the jellied", "the dagon'hai", "xarth", "ocellus"))
				{
					all.add("fractured archive - " + encounter + " - fastest overall (1 player)");
				}
				tab.setBosses(all);
				javax.swing.JPanel modeRow = (javax.swing.JPanel) panel.getComponent(0);
				javax.swing.JComboBox<?> full = (javax.swing.JComboBox<?>) modeRow.getComponent(0);
				assertEquals(9, full.getItemCount());
				assertEquals(9, full.getMaximumRowCount());
				assertEquals(1, modeRow.getComponentCount());
				assertEquals("Encounter", full.getAccessibleContext().getAccessibleName());
				modeRow.setSize(209, 32); // 225px sidebar minus horizontal padding
				modeRow.doLayout();
				assertEquals(209, full.getWidth());
				assertEquals(32, full.getHeight());
				assertEquals(guardian, variant.get(tab));
				assertEquals(before, generation.getLong(tab));
				full.setSelectedItem("Ocellus");
				assertEquals("fractured archive - ocellus - fastest overall (1 player)", variant.get(tab));
				assertEquals(before + 1, generation.getLong(tab));
			}
			catch (ReflectiveOperationException ex)
			{
				throw new AssertionError(ex);
			}
		});
	}

	@Test
	public void requestsFiftyLeaderboardRows()
	{
		assertEquals(50, BossesTab.LEADERBOARD_LIMIT);
	}
}
