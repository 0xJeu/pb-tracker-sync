package com.pbtracker;

import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicBoolean;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.components.LineComponent;
import net.runelite.client.ui.overlay.components.TitleComponent;
import org.junit.Test;
import static org.junit.Assert.*;

public class PreciseTimingOverlayTest
{
	@Test public void visibilityTransitionsAndRepeatedRendersStayBounded() throws Exception
	{
		AtomicBoolean visible = new AtomicBoolean(false);
		PreciseTimingOverlay overlay = new PreciseTimingOverlay(visible::get);
		BufferedImage image = new BufferedImage(400, 300, BufferedImage.TYPE_INT_ARGB);
		Graphics2D graphics = image.createGraphics();
		try
		{
			graphics.setFont(FontManager.getRunescapeFont());
			assertNull(overlay.render(graphics));
			assertTrue(overlay.getPanelComponent().getChildren().isEmpty());
			visible.set(true);
			Dimension first = overlay.render(graphics);
			assertNotNull(first);
			assertTrue("Rendered width: " + first.width, first.width >= 230 && first.width <= 245);
			assertTrue(first.height > 50 && first.height < 200);
			assertEquals(OverlayPosition.DYNAMIC, overlay.getPosition());
			assertTrue(overlay.isMovable());
			assertFalse(overlay.isResizable());
			assertEquals(overlay.guideFont, graphics.getFont());
			assertEquals(PbTrackerTheme.PANEL, overlay.getPanelComponent().getBackgroundColor());
			assertEquals(5, overlay.getPanelComponent().getChildren().size());
			LineComponent instruction = (LineComponent) overlay.getPanelComponent().getChildren().get(3);
			assertTrue(((String) field(instruction, "left")).contains("\"Enable precise timing\""));
			java.nio.file.Path preview = java.nio.file.Paths.get("build/precise-timing-overlay.png");
			java.nio.file.Files.createDirectories(preview.getParent());
			javax.imageio.ImageIO.write(image.getSubimage(0, 0, first.width, first.height), "png", preview.toFile());
			Object title = overlay.getPanelComponent().getChildren().get(0);
			assertTrue(title instanceof TitleComponent);
			assertEquals("Enable precise timing", field(title, "text"));
			assertEquals(PbTrackerTheme.GOLD_LIGHT, field(title, "color"));
			String[] lines = {"PB Tracker needs exact scoreboard times.", "1. Settings (Game settings) > All Settings",
				"2. Search \"precise\"; turn on \"Enable precise timing\".", "3. Reopen your scoreboard."};
			for (int i = 0; i < lines.length; i++)
			{
				Object line = overlay.getPanelComponent().getChildren().get(i + 1);
				assertTrue(line instanceof LineComponent);
				assertEquals(lines[i], field(line, "left"));
			}
			for (int i = 0; i < 20; i++)
			{
				assertEquals(first, overlay.render(graphics));
				assertEquals(5, overlay.getPanelComponent().getChildren().size());
			}
			visible.set(false);
			assertNull(overlay.render(graphics));
			assertTrue(overlay.getPanelComponent().getChildren().isEmpty());
			assertEquals(0, overlay.getPanelComponent().getBounds().width);
			assertNull(overlay.render(graphics));
		}
		finally
		{
			graphics.dispose();
		}
	}

	private Object field(Object component, String name) throws Exception
	{
		Field field = component.getClass().getDeclaredField(name);
		field.setAccessible(true);
		return field.get(component);
	}
}
