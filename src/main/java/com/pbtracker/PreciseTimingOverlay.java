package com.pbtracker;

import java.awt.Dimension;
import java.awt.Graphics2D;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import net.runelite.client.ui.overlay.OverlayPanel;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.components.LineComponent;
import net.runelite.client.ui.overlay.components.TitleComponent;

/** Display-only guidance; the caller owns login and precise-timing validation. */
final class PreciseTimingOverlay extends OverlayPanel
{
	private final BooleanSupplier shouldShow;
	boolean placementVisible = true;
	java.awt.Font guideFont = net.runelite.client.ui.FontManager.getRunescapeFont();

	PreciseTimingOverlay(BooleanSupplier shouldShow)
	{
		this.shouldShow = Objects.requireNonNull(shouldShow);
		setPosition(OverlayPosition.DYNAMIC);
		setMovable(true);
		setResizable(false);
		setLayer(net.runelite.client.ui.overlay.OverlayLayer.ABOVE_WIDGETS);
		setDynamicFont(false);
		setClearChildren(false);
		setPreferredSize(new Dimension(235, 0));
		panelComponent.setPreferredSize(new Dimension(235, 0));
		panelComponent.setBackgroundColor(PbTrackerTheme.PANEL);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		graphics.setFont(guideFont);
		panelComponent.getChildren().clear();
		if (!placementVisible || !shouldShow.getAsBoolean())
		{
			panelComponent.getBounds().setSize(0, 0);
			return null;
		}
		panelComponent.getChildren().add(TitleComponent.builder()
			.text("Enable precise timing").color(PbTrackerTheme.GOLD_LIGHT).build());
		line("PB Tracker needs exact scoreboard times.");
		line("1. Settings (Game settings) > All Settings");
		line("2. Search \"precise\"; turn on \"Enable precise timing\".");
		line("3. Reopen your scoreboard.");
		// RuneLite sizes the panel background using the previous render's child
		// dimensions. Measure with an empty clip so its very first frame is sized
		// correctly too, without painting text twice.
		Graphics2D measure = (Graphics2D) graphics.create();
		try
		{
			measure.setClip(0, 0, 0, 0);
			super.render(measure);
		}
		finally
		{
			measure.dispose();
		}
		return super.render(graphics);
	}

	private void line(String text)
	{
		panelComponent.getChildren().add(LineComponent.builder()
			.left(text).leftColor(PbTrackerTheme.TEXT).build());
	}
}
