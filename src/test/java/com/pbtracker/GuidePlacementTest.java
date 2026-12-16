package com.pbtracker;

import java.awt.Dimension;
import java.awt.Point;
import java.awt.Rectangle;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class GuidePlacementTest
{
	@Test public void compactTfaFitsBesideFixedModeBoardWithoutCoveringIt()
	{
		Rectangle board = new Rectangle(0, 0, 512, 334);
		Dimension guide = new Dimension(235, 280);
		Point p = GuidePlacement.locate(new Dimension(765, 503), guide, List.of(board));
		assertNotNull(p);
		assertFalse(board.intersects(new Rectangle(p, guide)));
		assertTrue(new Rectangle(0, 0, 765, 503).contains(new Rectangle(p, guide)));
	}
	@Test public void bothGuideSizesStayInsideCanvasAndAvoidBothInterfaces()
	{
		List<Rectangle> blocked = List.of(new Rectangle(20, 20, 650, 450), new Rectangle(680, 20, 300, 100));
		for (Dimension size : List.of(new Dimension(235, 160), new Dimension(270, 300)))
		{
			Point p = GuidePlacement.locate(new Dimension(1000, 800), size, blocked);
			assertNotNull(p);
			Rectangle guide = new Rectangle(p, size);
			assertTrue(new Rectangle(0, 0, 1000, 800).contains(guide));
			assertTrue(blocked.stream().noneMatch(guide::intersects));
		}
	}
	@Test public void centerRightAdaptsToCanvasAndAvoidsModal()
	{
		for (Dimension canvas : List.of(new Dimension(1500, 1000), new Dimension(1000, 700)))
		{
			Rectangle modal = new Rectangle(0, 0, 650, 500);
			Dimension size = new Dimension(270, 300);
			Point p = GuidePlacement.locate(canvas, size, List.of(modal));
			assertNotNull(p);
			assertEquals(canvas.width - size.width - 8, p.x);
			assertEquals((canvas.height - size.height) / 2, p.y);
			assertFalse(modal.intersects(new Rectangle(p, size)));
		}
	}
	@Test public void fallsBelowSettingsWhenRightSideIsTooNarrow()
	{
		Rectangle settings = new Rectangle(0, 0, 700, 450);
		Point p = GuidePlacement.locate(new Dimension(800, 800), new Dimension(235, 160), List.of(settings));
		assertNotNull(p);
		assertFalse(settings.intersects(new Rectangle(p, new Dimension(235, 160))));
	}
	@Test public void noSafeSpaceDoesNotCoverFullWindowModal()
	{
		assertNull(GuidePlacement.locate(new Dimension(765, 503), new Dimension(270, 300),
			List.of(new Rectangle(0, 0, 765, 503))));
	}
}
