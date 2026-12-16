package com.pbtracker;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPanel;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.components.LineComponent;
import net.runelite.client.ui.overlay.components.TitleComponent;

/** Passive guide: never selects a game tab or requests records from the game server. */
final class TfaProgressOverlay extends OverlayPanel
{
	private final BooleanSupplier visible;
	private final Supplier<TfaSyncProgress.Snapshot> progress;

	TfaProgressOverlay(BooleanSupplier visible, Supplier<TfaSyncProgress.Snapshot> progress)
	{
		this.visible = visible;
		this.progress = progress;
		setPosition(OverlayPosition.TOP_LEFT);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
		setDynamicFont(false);
		setClearChildren(false);
		setPreferredSize(new Dimension(270, 0));
		panelComponent.setPreferredSize(new Dimension(270, 0));
		panelComponent.setBackgroundColor(PbTrackerTheme.PANEL);
	}

	static String status(TfaSyncProgress.Section section)
	{
		if (section.checked()) return section.noRecords() ? "No records" : "Synced";
		if (section.readSizes == 0) return "Open tab";
		return section.readSizes < 8 ? section.readSizes + "/8 sizes read" : "Awaiting sync";
	}

	static Color color(TfaSyncProgress.Section section)
	{
		return section.checked() ? (section.noRecords() ? PbTrackerTheme.TEXT_DIM : SyncChecklistPanel.SYNCED)
			: PbTrackerTheme.GOLD_LIGHT;
	}

	@Override public Dimension render(Graphics2D graphics)
	{
		panelComponent.getChildren().clear();
		TfaSyncProgress.Snapshot snapshot = visible.getAsBoolean() ? progress.get() : null;
		if (snapshot == null)
		{
			panelComponent.getBounds().setSize(0, 0);
			return null;
		}
		panelComponent.getChildren().add(TitleComponent.builder().text("TFA sync: " + snapshot.checkedCount + " of 9 checked")
			.color(snapshot.complete() ? SyncChecklistPanel.SYNCED : PbTrackerTheme.GOLD_LIGHT).build());
		line("Open each encounter tab yourself.");
		line("Scroll to show all 8 team sizes.");
		line("Wait for saved times to be verified.");
		for (TfaSyncProgress.Section section : snapshot.sections)
		{
			panelComponent.getChildren().add(LineComponent.builder().left(section.name).right(status(section))
				.leftColor(PbTrackerTheme.TEXT).rightColor(color(section)).build());
		}
		Graphics2D measure = (Graphics2D) graphics.create();
		try { measure.setClip(0, 0, 0, 0); super.render(measure); }
		finally { measure.dispose(); }
		return super.render(graphics);
	}

	private void line(String text)
	{
		panelComponent.getChildren().add(LineComponent.builder().left(text).leftColor(PbTrackerTheme.TEXT).build());
	}
}
