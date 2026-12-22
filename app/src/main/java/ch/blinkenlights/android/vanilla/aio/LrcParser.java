/*
 * Copyright (C) 2026 Vanilla Music AIO contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package ch.blinkenlights.android.vanilla.aio;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses LRC lyrics ([mm:ss.xx] / [mm:ss.xxx]) and falls back to plain text for
 * untimed lyrics.
 */
public final class LrcParser {

	private LrcParser() {}

	public static final class Line {
		public final long timeMs;
		public final String text;

		public Line(long timeMs, String text) {
			this.timeMs = timeMs;
			this.text = text;
		}
	}

	public static final class Document {
		public final List<Line> lines;
		public final boolean synced;
		public final Map<String, String> meta;

		public Document(List<Line> lines, boolean synced, Map<String, String> meta) {
			this.lines = lines;
			this.synced = synced;
			this.meta = meta;
		}

		public boolean isEmpty() {
			if (lines.isEmpty()) return true;
			for (Line l : lines) {
				if (l.text != null && !l.text.trim().isEmpty()) return false;
			}
			return true;
		}

		public String title() { return meta.get("ti"); }
		public String artist() { return meta.get("ar"); }
		public String album() { return meta.get("al"); }
	}

	private static final Pattern TIME_TAG = Pattern.compile("^\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]");
	private static final Pattern META_TAG = Pattern.compile("^\\[([a-zA-Z#]+):(.*)\\]$");
	private static final Pattern ENHANCED = Pattern.compile("<\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?>");

	public static Document parse(String raw) {
		Map<String, String> meta = new HashMap<>();
		List<Line> timed = new ArrayList<>();
		List<String> plainLines = new ArrayList<>();
		if (raw == null) raw = "";
		String normalized = raw.replace("\r\n", "\n").replace('\r', '\n');
		String[] rows = normalized.split("\n", -1);

		int offset = 0;
		// first pass: offset may appear anywhere
		for (String row : rows) {
			String t = row.trim();
			Matcher m = META_TAG.matcher(t);
			if (m.matches() && m.group(1).equalsIgnoreCase("offset")) {
				try {
					offset = Integer.parseInt(m.group(2).trim());
				} catch (Exception ignored) {
				}
			}
		}

		boolean hasTimestamps = false;
		for (String row : rows) {
			String t = row.trim();
			if (t.isEmpty()) {
				plainLines.add("");
				continue;
			}
			// pure metadata line
			Matcher mm = META_TAG.matcher(t);
			if (mm.matches() && !TIME_TAG.matcher(t).find()) {
				meta.put(mm.group(1).toLowerCase(), mm.group(2).trim());
				continue;
			}
			List<Long> stamps = new ArrayList<>();
			int idx = 0;
			while (idx < t.length()) {
				Matcher tm = TIME_TAG.matcher(t);
				if (!tm.region(idx, t.length()).lookingAt()) break;
				long min = Long.parseLong(tm.group(1));
				long sec = Long.parseLong(tm.group(2));
				String frac = tm.group(3);
				long ms = 0;
				if (frac != null) {
					if (frac.length() == 1) ms = Long.parseLong(frac) * 100;
					else if (frac.length() == 2) ms = Long.parseLong(frac) * 10;
					else ms = Long.parseLong(frac);
				}
				stamps.add(Math.max(0, min * 60000L + sec * 1000L + ms - offset));
				idx = tm.end();
			}
			if (!stamps.isEmpty()) {
				hasTimestamps = true;
				String text = t.substring(idx).trim();
				text = ENHANCED.matcher(text).replaceAll("").trim();
				for (long ts : stamps) {
					timed.add(new Line(ts, text));
				}
			} else {
				plainLines.add(t);
			}
		}

		if (hasTimestamps) {
			Collections.sort(timed, new Comparator<Line>() {
				@Override
				public int compare(Line a, Line b) {
					return Long.compare(a.timeMs, b.timeMs);
				}
			});
			return new Document(timed, true, meta);
		}

		// Plain lyrics: trim leading/trailing blank lines
		int start = 0, end = plainLines.size();
		while (start < end && plainLines.get(start).trim().isEmpty()) start++;
		while (end > start && plainLines.get(end - 1).trim().isEmpty()) end--;
		List<Line> lines = new ArrayList<>();
		for (int i = start; i < end; i++) {
			lines.add(new Line(-1, plainLines.get(i)));
		}
		return new Document(lines, false, meta);
	}

	/** Returns the timestamped text if synced, else original plain lyrics. */
	public static String toLrcText(Document doc) {
		if (doc == null) return "";
		StringBuilder sb = new StringBuilder();
		if (doc.synced) {
			if (doc.artist() != null) sb.append("[ar:").append(doc.artist()).append("]\n");
			if (doc.title() != null) sb.append("[ti:").append(doc.title()).append("]\n");
			if (doc.album() != null) sb.append("[al:").append(doc.album()).append("]\n");
			for (Line l : doc.lines) {
				sb.append(formatTime(l.timeMs)).append(l.text).append('\n');
			}
		} else {
			for (Line l : doc.lines) {
				sb.append(l.text).append('\n');
			}
		}
		return sb.toString().trim();
	}

	public static String formatTime(long ms) {
		long m = ms / 60000L;
		long s = (ms % 60000L) / 1000L;
		long cs = (ms % 1000L) / 10L;
		return String.format("[%02d:%02d.%02d]", m, s, cs);
	}
}
