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
	// A time shown without fractional precision: never synced, only reported as a diagnostic.
	private static final Pattern ROUNDED_TIME = Pattern.compile("(?:(\\d{1,3}):)?(\\d{1,2}):([0-5]\\d)");
	private static final Map<String, String> SECTIONS = new LinkedHashMap<>();
	static
	{
		for (String section : List.of("Overall", "Archive Guardian", "Ezekiel", "Bork and the Smorks",
			"Moia", "Dreadnoth the Jellied", "The Dagon'hai", "Xarth", "Ocellus"))
		{
			SECTIONS.put(section.toLowerCase(Locale.ROOT), section);
		}
		SECTIONS.put("dreadnoth", "Dreadnoth the Jellied");
		SECTIONS.put("bork", "Bork and the Smorks");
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
		collect(root, result, java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()), 0, 0);
		return result;
	}

	private static void collect(Widget widget, List<Cell> cells, java.util.Set<Widget> seen, int parentX, int parentY)
	{
		if (widget == null || !seen.add(widget) || widget.isHidden()) return;
		String text = widget.getText();
		// Read loaded table content in layout coordinates, not clipped canvas bounds.
		// Ignore scroll offsets: scrolling must not change which team rows we read.
		// Hidden tables remain excluded; no widgets or game actions are modified.
		int x = parentX + widget.getRelativeX();
		int y = parentY + widget.getRelativeY();
		Rectangle bounds = new Rectangle(x, y, widget.getWidth(), widget.getHeight());
		if (text != null && !text.isBlank() && bounds != null
			&& bounds.x >= 0 && bounds.y >= 0 && bounds.width > 0 && bounds.height > 0)
		{
			cells.add(new Cell(text, bounds));
		}
		for (Widget[] children : new Widget[][] { widget.getChildren(), widget.getDynamicChildren(), widget.getStaticChildren() })
		{
			if (children != null) for (Widget child : children) collect(child, cells, seen, x, y);
		}
	}

	private static boolean sameRow(Cell a, Cell b)
	{
		return Math.abs(a.bounds.getCenterY() - b.bounds.getCenterY()) <= Math.max(3, Math.min(a.bounds.height, b.bounds.height) / 2.0);
	}

	/** Parse only structurally isolated tables, never a flattened multi-table coordinate space.
	 * A unique-header subtree is consumed once, including when its records are invalid.
	 */
	static Map<String, Double> parseTables(Widget root)
	{
		Map<String, Double> result = new LinkedHashMap<>();
		java.util.Set<String> duplicates = new java.util.HashSet<>();
		parseTables(root, result, duplicates,
			java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()));
		return result;
	}

	private static void parseTables(Widget root, Map<String, Double> result,
		java.util.Set<String> duplicates, java.util.Set<Widget> seen)
	{
		if (root == null || !seen.add(root) || root.isHidden()) return;
		List<Cell> table = cells(root);
		long headers = table.stream().filter(c -> c.text.equalsIgnoreCase("Personal")).count();
		if (headers == 1)
		{
			for (Map.Entry<String, Double> entry : parse(table).entrySet())
			{
				String key = entry.getKey();
				if (duplicates.contains(key)) continue;
				if (result.containsKey(key))
				{
					result.remove(key);
					duplicates.add(key);
				}
				else result.put(key, entry.getValue());
			}
			return;
		}
		if (headers == 0) return;
		for (Widget[] children : new Widget[][] {root.getChildren(), root.getDynamicChildren(), root.getStaticChildren()})
		{
			if (children != null) for (Widget child : children) parseTables(child, result, duplicates, seen);
		}
	}

	static Map<String, Double> parse(List<Cell> cells)
	{
		return scan(cells).pbs;
	}

	static final class Scan
	{
		final Map<String, Map<Integer, Double>> rows = new LinkedHashMap<>();
		final Map<String, Double> pbs = new LinkedHashMap<>();
		/** Rows whose Personal time had no fractional precision (key -> whole seconds). Diagnostics only. */
		final Map<String, Double> rounded = new LinkedHashMap<>();
	}

	/**
	 * Accepts a scan only when two consecutive reads (one capture period apart)
	 * saw identical rows. A tab change can repaint the section label and its
	 * rows on different frames; one read could pair a section with another
	 * section's times, and an encounter time is shorter than Overall.
	 */
	static final class StableReader
	{
		private Map<String, Map<Integer, Double>> pending;

		boolean stable(Scan scan)
		{
			if (scan.rows.equals(pending)) return true;
			pending = scan.rows;
			return false;
		}

		void reset()
		{
			pending = null;
		}
	}

	static Scan scanTables(Widget root)
	{
		Scan result = new Scan();
		scanTables(root, result, new java.util.HashSet<>(),
			java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()));
		return result;
	}

	private static void scanTables(Widget root, Scan result, java.util.Set<String> duplicates,
		java.util.Set<Widget> seen)
	{
		if (root == null || !seen.add(root) || root.isHidden()) return;
		List<Cell> table = cells(root);
		long headers = table.stream().filter(c -> c.text.equalsIgnoreCase("Personal")).count();
		if (headers == 1)
		{
			Scan parsed = scan(table);
			result.rounded.putAll(parsed.rounded);
			for (String section : parsed.rows.keySet())
			{
				if (duplicates.contains(section)) continue;
				if (result.rows.remove(section) != null) duplicates.add(section);
				else result.rows.put(section, parsed.rows.get(section));
			}
			result.pbs.clear();
			result.rows.forEach((section, rows) -> rows.forEach((size, seconds) -> {
				if (seconds > 0) result.pbs.put(key(section, size), seconds);
			}));
			return;
		}
		if (headers == 0) return;
		for (Widget[] children : new Widget[][] {root.getChildren(), root.getDynamicChildren(), root.getStaticChildren()})
			if (children != null) for (Widget child : children) scanTables(child, result, duplicates, seen);
	}

	static String key(String section, int size)
	{
		return BASE + (section.equals("Overall") ? "" : " - " + section)
			+ " - Fastest Overall (" + sizeLabel(size) + ")";
	}

	/** Team-size suffix shared with the website's allowlist: "solo", then "N players" (same as CoX/Nightmare). */
	static String sizeLabel(int size)
	{
		return size == 1 ? "solo" : size + " players";
	}

	static Scan scan(List<Cell> cells)
	{
		Scan observation = new Scan();
		Map<String, Double> result = observation.pbs;
		cells = new ArrayList<>(cells);
		cells.removeIf(c -> c.bounds.x < 0 || c.bounds.y < 0 || c.bounds.width <= 0 || c.bounds.height <= 0);
		if (cells.stream().anyMatch(c -> c.text.toLowerCase(Locale.ROOT).contains("practice")
			&& !c.text.equalsIgnoreCase("Completions (Practice)"))) return observation;
		List<Cell> personalHeaders = new ArrayList<>();
		for (Cell c : cells) if (c.text.equalsIgnoreCase("Personal")) personalHeaders.add(c);
		if (personalHeaders.size() != 1) return observation;
		Cell personal = personalHeaders.get(0);
		Cell global = null;
		String section = null;
		for (Cell c : cells)
		{
			if (!sameRow(c, personal)) continue;
			if (c.text.equalsIgnoreCase("Global") && c.bounds.getCenterX() > personal.bounds.getCenterX())
			{
				if (global != null) return observation;
				global = c;
			}
			String candidate = SECTIONS.get(c.text.toLowerCase(Locale.ROOT));
			if (candidate != null && c.bounds.getCenterX() < personal.bounds.getCenterX())
			{
				if (section != null) return observation;
				section = candidate;
			}
		}
		if (section == null || global == null) return observation;
		Cell completion = null;
		for (Cell c : cells)
		{
			if (c.text.equalsIgnoreCase("Completion Time") && c.bounds.y > personal.bounds.y
				&& c.bounds.getCenterX() < personal.bounds.getCenterX())
			{
				if (completion != null) return observation;
				completion = c;
			}
		}
		if (completion == null) return observation;
		double columnRadius = (global.bounds.getCenterX() - personal.bounds.getCenterX()) / 2;
		java.util.Set<String> sizes = new java.util.HashSet<>();
		for (Cell label : cells)
		{
			Matcher size = SIZE.matcher(label.text);
			if (!size.matches() || label.bounds.y <= completion.bounds.y
				|| label.bounds.getCenterX() >= personal.bounds.getCenterX()) continue;
			if (!sizes.add(size.group(1))) return new Scan();
			List<Cell> values = new ArrayList<>();
			for (Cell c : cells)
			{
				if (sameRow(label, c) && Math.abs(c.bounds.getCenterX() - personal.bounds.getCenterX()) < columnRadius)
				{
					values.add(c);
				}
			}
			if (values.size() != 1) continue;
			int team = Integer.parseInt(size.group(1));
			if (values.get(0).text.equals("-"))
			{
				observation.rows.computeIfAbsent(section, ignored -> new LinkedHashMap<>()).put(team, 0.0);
				continue;
			}
			Matcher time = TIME.matcher(values.get(0).text);
			// Require fractional precision: rounded whole seconds can falsely beat a precise PB.
			if (!time.matches())
			{
				Matcher whole = ROUNDED_TIME.matcher(values.get(0).text);
				if (whole.matches() && (whole.group(1) == null || Integer.parseInt(whole.group(2)) < 60))
				{
					observation.rounded.put(key(section, team), (whole.group(1) == null ? 0 : Integer.parseInt(whole.group(1)) * 3600.0)
						+ Integer.parseInt(whole.group(2)) * 60.0 + Integer.parseInt(whole.group(3)));
				}
				continue;
			}
			int minutes = Integer.parseInt(time.group(2));
			if (time.group(1) != null && minutes >= 60) continue;
			double seconds = (time.group(1) == null ? 0 : Integer.parseInt(time.group(1)) * 3600.0)
				+ minutes * 60.0 + Double.parseDouble(time.group(3) + "." + time.group(4));
			if (seconds <= 0 || !Double.isFinite(seconds)) continue;
			result.put(key(section, team), seconds);
			observation.rows.computeIfAbsent(section, ignored -> new LinkedHashMap<>()).put(team, seconds);
		}
		return observation;
	}
}
