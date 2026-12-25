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

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MusicBrainz + Cover Art Archive search returning several cover candidates.
 */
public final class CoverClient {

	private CoverClient() {}

	private static final String CAA_BASE = "https://coverartarchive.org/release-group/";
	private static long sLastMusicBrainzCall = 0;

	public static final class Candidate {
		public String mbid = "";
		public String title = "";
		public String artist = "";
		public String year = "";
		public String type = "";
		public String source = "";
		public String mediumUrl = "";
		public String largeUrl = "";
		public byte[] embedded;
		public byte[] image;
		public int width;
		public int height;
	}

	private static String esc(String s) {
		if (s == null) return "";
		return s.replaceAll("[+\\-!(){}\\[\\]^\"~*?:\\\\/|]", " ").trim();
	}

	private static String mbGet(String url) throws Exception {
		long now = System.currentTimeMillis();
		long wait = 1100 - (now - sLastMusicBrainzCall);
		if (wait > 0) {
			try {
				Thread.sleep(wait);
			} catch (InterruptedException ignored) {
			}
		}
		sLastMusicBrainzCall = System.currentTimeMillis();
		return AioHttp.getString(url);
	}

	private static String joinArtists(JSONObject o) {
		JSONArray credits = o.optJSONArray("artist-credit");
		if (credits == null) return "";
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < credits.length(); i++) {
			JSONObject c = credits.optJSONObject(i);
			if (c == null) continue;
			String n = c.optString("name", "");
			if (n.isEmpty()) {
				JSONObject ar = c.optJSONObject("artist");
				if (ar != null) n = ar.optString("name", "");
			}
			if (n.isEmpty()) continue;
			if (sb.length() > 0) sb.append(" / ");
			sb.append(n);
		}
		return sb.toString();
	}

	private static String joinTypes(JSONObject o) {
		String primary = o.optString("primary-type", "");
		StringBuilder sb = new StringBuilder(primary == null ? "" : primary);
		JSONArray sec = o.optJSONArray("secondary-types");
		if (sec != null) {
			for (int i = 0; i < sec.length(); i++) {
				String s = sec.optString(i, "");
				if (!s.isEmpty()) {
					if (sb.length() > 0) sb.append(" · ");
					sb.append(s);
				}
			}
		}
		return sb.toString();
	}

	/**
	 * Searches for cover candidates. No images are downloaded here.
	 */
	public static List<Candidate> search(String title, String artist, String album) throws Exception {
		Map<String, Candidate> map = new LinkedHashMap<>();
		String al = AioHttp.safeName(album);
		String ar = AioHttp.safeName(artist);
		String ti = AioHttp.safeName(title);
		Throwable lastError = null;

		if (!al.isEmpty()) {
			String q = "releasegroup:\"" + esc(al) + "\"";
			if (!ar.isEmpty()) q += " AND artist:\"" + esc(ar) + "\"";
			try {
				searchReleaseGroups(q, map);
			} catch (Throwable t) {
				lastError = t;
			}
			if (map.isEmpty() && !ar.isEmpty()) {
				try {
					searchReleaseGroups("releasegroup:\"" + esc(al) + "\"", map);
				} catch (Throwable t) {
					lastError = t;
				}
			}
		}
		if (map.size() < 4 && !ti.isEmpty()) {
			String q = "recording:\"" + esc(ti) + "\"";
			if (!ar.isEmpty()) q += " AND artist:\"" + esc(ar) + "\"";
			try {
				searchRecordingsForGroups(q, map, ar);
			} catch (Throwable t) {
				// keep release-group results even if the recording search fails
				if (lastError == null) lastError = t;
			}
		}
		// Only surface an error when we could not produce any result at all;
		// otherwise the picker still shows what we have.
		if (map.isEmpty() && lastError != null) {
			throw lastError instanceof Exception ? (Exception) lastError
					: new Exception(lastError.getMessage() == null ? lastError.toString() : lastError.getMessage());
		}
		return new ArrayList<>(map.values());
	}

	private static void searchReleaseGroups(String query, Map<String, Candidate> map) throws Exception {
		String url = "https://musicbrainz.org/ws/2/release-group?query=" + AioHttp.urlEncode(query) + "&limit=12&fmt=json";
		JSONObject root = new JSONObject(mbGet(url));
		JSONArray arr = root.optJSONArray("release-groups");
		if (arr == null) return;
		for (int i = 0; i < arr.length(); i++) {
			JSONObject rg = arr.optJSONObject(i);
			if (rg == null) continue;
			String id = rg.optString("id", "");
			if (id.isEmpty() || map.containsKey(id)) continue;
			Candidate c = new Candidate();
			c.mbid = id;
			c.title = rg.optString("title", "");
			c.artist = joinArtists(rg);
			String date = rg.optString("first-release-date", "");
			if (date.length() >= 4) c.year = date.substring(0, 4);
			c.type = joinTypes(rg);
			c.mediumUrl = CAA_BASE + id + "/front-500";
			c.largeUrl = CAA_BASE + id + "/front-1200";
			map.put(id, c);
		}
	}

	private static void searchRecordingsForGroups(String query, Map<String, Candidate> map, String fallbackArtist) throws Exception {
		String url = "https://musicbrainz.org/ws/2/recording?query=" + AioHttp.urlEncode(query) + "&limit=6&fmt=json";
		JSONObject root = new JSONObject(mbGet(url));
		JSONArray recs = root.optJSONArray("recordings");
		if (recs == null) return;
		for (int i = 0; i < recs.length(); i++) {
			JSONObject rec = recs.optJSONObject(i);
			if (rec == null) continue;
			String recArtist = joinArtists(rec);
			if (recArtist.isEmpty()) recArtist = fallbackArtist;
			JSONArray releases = rec.optJSONArray("releases");
			if (releases == null) continue;
			for (int j = 0; j < releases.length(); j++) {
				JSONObject rel = releases.optJSONObject(j);
				if (rel == null) continue;
				JSONObject rg = rel.optJSONObject("release-group");
				if (rg == null) continue;
				String id = rg.optString("id", "");
				if (id.isEmpty() || map.containsKey(id)) continue;
				Candidate c = new Candidate();
				c.mbid = id;
				c.title = rg.optString("title", rel.optString("title", ""));
				c.artist = recArtist;
				String date = rg.optString("first-release-date", rel.optString("date", ""));
				if (date.length() >= 4) c.year = date.substring(0, 4);
				c.type = joinTypes(rg);
				c.mediumUrl = CAA_BASE + id + "/front-500";
				c.largeUrl = CAA_BASE + id + "/front-1200";
				map.put(id, c);
			}
		}
	}

	/** Downloads one image. Returns null on any failure (e.g. 404 - no cover). */
	public static byte[] fetchImage(String url) {
		try {
			return AioHttp.getBytes(url, "image/*");
		} catch (Throwable t) {
			return null;
		}
	}
}
