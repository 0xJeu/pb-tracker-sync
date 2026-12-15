package com.pbtracker;

import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.runelite.api.widgets.Widget;
import net.runelite.client.util.Text;

/** Reads the labelled, visible Personal column, never party/global/daily records.
 * Layout is deliberately validated rather than relying on dynamic child indices.
 * Unknown or incomplete layouts fail closed; scrolling/tab changes are read again.
 */
final class TfaScoreboard
{
	// RuneLite gameval InterfaceID.TFA_STATS; numeric form also builds against
	// older RuneLite releases used by the plugin's local dev harness.
	static final int GROUP = 979;
	static final int TABLES = (GROUP << 16) | 34;
	static final String BASE = "Fractured Archive";
	private static final Pattern SIZE = Pattern.compile("([1-8]) players?", Pattern.CASE_INSENSITIVE);
	private static final Pattern TIME = Pattern.compile("(?:(\\d{1,3}):)?(\\d{1,2}):([0-5]\\d)\\.(\\d{1,2})");
	private static final Map<String, String> SECTIONS = new LinkedHashMap<>();
	static
	{
		for (String section : List.of("Overall", "Archive Guardian", "Ezekiel", "Bork and the Smorks",
			"Moia", "Dreadnoth the Jellied", "The Dagon'hai", "Xarth", "Ocellus"))
		{
			SECTIONS.put(section.toLowerCase(Locale.ROOT), section);
		}
	}

	static final class Cell
	{
		final String text;
		final Rectangle bounds;
		Cell(String text, Rectangle bounds)
		{
			this.text = Text.removeTags(text).replace('\u00a0', ' ').trim();
			this.bounds = new Rectangle(bounds);
		}
	}

	static List<Cell> cells(Widget root)
	{
		List<Cell> result = new ArrayList<>();
		collect(root, result, java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()));
		return result;
	}

	private static void collect(Widget widget, List<Cell> cells, java.util.Set<Widget> seen)
	{
		if (widget == null || !seen.add(widget) || widget.isHidden()) return;
		String text = widget.getText();
		Rectangle bounds = widget.getBounds();
		if (text != null && !text.isBlank() && bounds.width > 0 && bounds.height > 0)
		{
			cells.add(new Cell(text, bounds));
		}
		for (Widget[] children : new Widget[][] { widget.getChildren(), widget.getDynamicChildren(), widget.getStaticChildren() })
		{
			if (children != null) for (Widget child : children) collect(child, cells, seen);
		}
	}

	private static boolean sameRow(Cell a, Cell b)
	{
		return Math.abs(a.bounds.getCenterY() - b.bounds.getCenterY()) <= Math.max(3, Math.min(a.bounds.height, b.bounds.height) / 2.0);
	}

	static Map<String, Double> parse(List<Cell> cells)
	{
		Map<String, Double> result = new LinkedHashMap<>();
		if (cells.stream().anyMatch(c -> c.text.toLowerCase(Locale.ROOT).contains("practice"))) return result;
		List<Cell> personalHeaders = new ArrayList<>();
		for (Cell c : cells) if (c.text.equalsIgnoreCase("Personal")) personalHeaders.add(c);
		if (personalHeaders.size() != 1) return result;
		Cell personal = personalHeaders.get(0);
		Cell global = null;
		String section = null;
		for (Cell c : cells)
		{
			if (!sameRow(c, personal)) continue;
			if (c.text.equalsIgnoreCase("Global") && c.bounds.getCenterX() > personal.bounds.getCenterX()) global = c;
			String candidate = SECTIONS.get(c.text.toLowerCase(Locale.ROOT));
			if (candidate != null && c.bounds.getCenterX() < personal.bounds.getCenterX())
			{
				if (section != null) return result;
				section = candidate;
			}
		}
		if (section == null || global == null) return result;
		Cell completion = null;
		for (Cell c : cells)
		{
			if (c.text.equalsIgnoreCase("Completion Time") && c.bounds.y > personal.bounds.y
				&& c.bounds.getCenterX() < personal.bounds.getCenterX())
			{
				if (completion != null) return result;
				completion = c;
			}
		}
		if (completion == null) return result;
		double columnRadius = (global.bounds.getCenterX() - personal.bounds.getCenterX()) / 2;
		java.util.Set<String> sizes = new java.util.HashSet<>();
		for (Cell label : cells)
		{
			Matcher size = SIZE.matcher(label.text);
			if (!size.matches() || label.bounds.y <= completion.bounds.y
				|| label.bounds.getCenterX() >= personal.bounds.getCenterX()) continue;
			if (!sizes.add(size.group(1))) return new LinkedHashMap<>();
			List<Cell> values = new ArrayList<>();
			for (Cell c : cells)
			{
				if (sameRow(label, c) && Math.abs(c.bounds.getCenterX() - personal.bounds.getCenterX()) < columnRadius)
				{
					values.add(c);
				}
			}
			if (values.size() != 1) continue;
			Matcher time = TIME.matcher(values.get(0).text);
			// Require fractional precision: rounded whole seconds can falsely beat a precise PB.
			if (!time.matches()) continue;
			int minutes = Integer.parseInt(time.group(2));
			if (time.group(1) != null && minutes >= 60) continue;
			double seconds = (time.group(1) == null ? 0 : Integer.parseInt(time.group(1)) * 3600.0)
				+ minutes * 60.0 + Double.parseDouble(time.group(3) + "." + time.group(4));
			if (seconds <= 0 || !Double.isFinite(seconds)) continue;
			String key = BASE + (section.equals("Overall") ? "" : " - " + section)
				+ " - Fastest Overall (" + size.group(1) + " player)";
			result.put(key, seconds);
		}
		return result;
	}
}
