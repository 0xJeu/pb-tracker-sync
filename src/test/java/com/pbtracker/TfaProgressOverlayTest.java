package com.pbtracker;

import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.imageio.ImageIO;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.OverlayLayer;
import org.junit.Test;
import static org.junit.Assert.*;

public class TfaProgressOverlayTest
{
	static Map<Integer, Double> emptySizes()
	{
		Map<Integer, Double> rows = new LinkedHashMap<>();
		for (int size = 1; size <= 8; size++) rows.put(size, 0d);
		return rows;
	}

	@Test public void scoreboardGuideShowsVerifiedAndRemainingSectionsWithoutActingOnGame() throws Exception
	{
		TfaSyncProgress progress = new TfaSyncProgress();
		Map<Integer, Double> overall = emptySizes();
		overall.put(2, 1447.2);
		progress.observe("local", Map.of("Overall", overall, "Archive Guardian", emptySizes(), "Ocellus", Map.of(2, 559.8)));
		SyncClient.PbEntryDto pb = new SyncClient.PbEntryDto();
		pb.boss = TfaScoreboard.key("Overall", 2);
		pb.timeSeconds = 1447.2;
		progress.confirm("local", List.of(pb));
		AtomicBoolean visible = new AtomicBoolean(true);
		TfaProgressOverlay overlay = new TfaProgressOverlay(visible::get, () -> progress.snapshot("local"));
		BufferedImage image = new BufferedImage(320, 350, BufferedImage.TYPE_INT_ARGB);
		Graphics2D graphics = image.createGraphics();
		try
		{
			graphics.setFont(new java.awt.Font("SansSerif", java.awt.Font.PLAIN, 11));
			Dimension size = overlay.render(graphics);
			assertEquals(FontManager.getRunescapeFont(), graphics.getFont());
			assertFalse(overlay.isResizable());
			assertTrue(size.width >= 230 && size.width <= 245);
			assertTrue(size.height > 100 && size.height < 340);
			assertEquals(OverlayLayer.ABOVE_WIDGETS, overlay.getLayer());
			assertEquals(2, progress.snapshot("local").checkedCount);
			assertEquals("Synced", TfaProgressOverlay.status(progress.snapshot("local").sections.get(0)));
			assertEquals("No records", TfaProgressOverlay.status(progress.snapshot("local").sections.get(1)));
			assertEquals("Open tab", TfaProgressOverlay.status(progress.snapshot("local").sections.get(2)));
			assertEquals("1/8 sizes read", TfaProgressOverlay.status(progress.snapshot("local").sections.get(8)));
			for (int repeat = 0; repeat < 5; repeat++) assertEquals(size, overlay.render(graphics));
			File output = new File("build/tfa-progress-overlay.png");
			output.getParentFile().mkdirs();
			ImageIO.write(image, "png", output);
			visible.set(false);
			assertNull(overlay.render(graphics));
			assertTrue(overlay.getPanelComponent().getChildren().isEmpty());
		}
		finally { graphics.dispose(); }
	}
}
