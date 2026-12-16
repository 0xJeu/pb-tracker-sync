package com.pbtracker;

import java.awt.Dimension;
import java.awt.Point;
import java.awt.Rectangle;
import java.util.List;

/** Pure screen-layout calculation; never changes game widgets. */
final class GuidePlacement
{
	static Point locate(Dimension canvas, Dimension guide, List<Rectangle> blocked)
	{
		int gap = 8;
		if (guide.width <= 0 || guide.height <= 0) return null;
		int right = canvas.width - guide.width - gap;
		int middle = Math.max(gap, (canvas.height - guide.height) / 2);
		java.util.ArrayList<Point> candidates = new java.util.ArrayList<>();
		candidates.add(new Point(right, middle));
		for (Rectangle box : blocked)
		{
			candidates.add(new Point(box.x + box.width + gap, middle));
			candidates.add(new Point(right, box.y + box.height + gap));
			candidates.add(new Point(right, box.y - guide.height - gap));
			candidates.add(new Point(box.x - guide.width - gap, middle));
		}
		for (Point candidate : candidates)
		{
			Rectangle area = new Rectangle(candidate, guide);
			if (area.x < gap || area.y < gap || area.x + area.width > canvas.width - gap
				|| area.y + area.height > canvas.height - gap) continue;
			if (blocked.stream().noneMatch(area::intersects)) return candidate;
		}
		// No safe space: keep guidance in Setup rather than obscure the interface.
		return null;
	}
}
